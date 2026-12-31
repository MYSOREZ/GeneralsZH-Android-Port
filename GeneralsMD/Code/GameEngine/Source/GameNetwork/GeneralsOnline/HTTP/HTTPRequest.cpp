#include "GameNetwork/GeneralsOnline/HTTP/HTTPRequest.h"
#include "GameNetwork/GeneralsOnline/OnlineServices_Init.h"
#include "GameNetwork/GeneralsOnline/HTTP/HTTPManager.h"
#include "GameNetwork/GeneralsOnline/NGMP_interfaces.h"
#include "GXTrace.h"

#include <cstring>
#include <string>

// GeneralsX @feature Android port 13/09/2026 Token redaction for [GX-NET].
//
// NetworkLog's own release-build redaction throws away the entire response
// whenever it contains the word "token", which is every auth response -- so
// the log says "<redacted>" exactly where the interesting answer was. This
// replaces the token VALUE and keeps the rest of the body, because "which
// field came back, with what result code" is the whole question when sign-in
// fails.
static std::string GXRedactTokens(const std::string& in)
{
	static const char* const fields[] = {
		"\"session_token\":", "\"refresh_token\":", "\"access_token\":"
	};

	std::string out = in;
	for (const char* field : fields)
	{
		size_t at = 0;
		while ((at = out.find(field, at)) != std::string::npos)
		{
			size_t open = out.find('"', at + strlen(field));
			if (open == std::string::npos)
			{
				break;
			}
			size_t close = out.find('"', open + 1);
			if (close == std::string::npos)
			{
				break;
			}
			const size_t len = close - open - 1;
			if (len == 0)
			{
				at = close + 1;
				continue;
			}
			char replacement[64];
			snprintf(replacement, sizeof(replacement), "\"<token, %zu chars>\"", len);
			out.replace(open, close - open + 1, replacement);
			at = open + strlen(replacement);
		}
	}
	return out;
}

// A response body can be a whole HTML error page from something between us
// and the API; one failure should not push the rest of the session out of
// the log.
static std::string GXSnippet(const std::string& in, size_t maxLen)
{
	std::string flat = in;
	for (char& c : flat)
	{
		if (c == '\n' || c == '\r' || c == '\t')
		{
			c = ' ';
		}
	}
	if (flat.size() <= maxLen)
	{
		return flat;
	}
	return flat.substr(0, maxLen) + "... (" + std::to_string(in.size()) + " bytes total)";
}

size_t WriteMemoryCallback(void* contents, size_t sizePerByte, size_t numBytes, void* userp)
{
	size_t trueNumBytes = sizePerByte * numBytes;

	HTTPRequest* pRequest = (HTTPRequest*)userp;
	pRequest->OnResponsePartialWrite((uint8_t*)contents, trueNumBytes);
	return trueNumBytes;
}

HTTPRequest::HTTPRequest(EHTTPVerb httpVerb, EIPProtocolVersion protover, const char* szURI, std::map<std::string, std::string>& inHeaders, std::function<void(bool bSuccess, int statusCode, std::string strBody, HTTPRequest* pReq)> completionCallback,
	std::function<void(size_t bytesReceived)> progressCallback /*= nullptr*/, int timeoutMS/*= -1*/) noexcept
{	
	m_pCURL = curl_easy_init();

	// -1 means use default
	if (timeoutMS > 0)
	{
		m_timeoutMS = timeoutMS;
	}

	m_httpVerb = httpVerb;
	m_protover = protover;
	m_strURI = szURI;
	m_completionCallback = completionCallback;

	m_mapHeaders = inHeaders;

	m_progressCallback = progressCallback;
}

HTTPRequest::~HTTPRequest()
{
	HTTPManager* pHTTPManager = NGMP_OnlineServicesManager::GetInstance()->GetHTTPManager();
	pHTTPManager->RemoveHandleFromMulti(m_pCURL);

	curl_easy_cleanup(m_pCURL);

	m_vecBuffer.clear();

    if (headers)
	{
        curl_slist_free_all(headers);
		headers = nullptr;
    }
}


void HTTPRequest::SetPostData(const char* szPostData)
{
	// TODO_HTTP: Error if verb isnt post
	m_strPostData = std::string(szPostData);

	NetworkLog(ELogVerbosity::LOG_DEBUG, "[%p|%s|Verb %d] Transfer is created: Body is %s", this, m_strURI.c_str(), m_httpVerb, szPostData);
}

void HTTPRequest::SetPostDataBuffer(std::vector<uint8_t> vecBuffer)
{
	m_vecPostDataBuffer = std::move(vecBuffer);
}

void HTTPRequest::StartRequest()
{
	m_bIsStarted = true;
	m_bIsComplete = false;

	m_vecBuffer.resize(g_initialBufSize);

	m_currentBufSize_Used = 0;

	NetworkLog(ELogVerbosity::LOG_DEBUG, "[%p|%s|Verb %d] Transfer is starting: Body is %s", this, m_strURI.c_str(), m_httpVerb, m_strPostData.c_str());
	// A presigned upload URL carries its signature in the query: trace the path and size only.
	if (!m_vecPostDataBuffer.empty())
	{
		GX_NET_TRACE("-> verb %d %s  binary body, %zu bytes\n", m_httpVerb,
			m_strURI.substr(0, m_strURI.find('?')).c_str(), m_vecPostDataBuffer.size());
	}
	else
	{
		GX_NET_TRACE("-> verb %d %s  body=%s\n", m_httpVerb, m_strURI.c_str(),
			GXSnippet(GXRedactTokens(m_strPostData), 300).c_str());
	}
	PlatformStartRequest();
}

void HTTPRequest::OnResponsePartialWrite(std::uint8_t* pBuffer, size_t numBytes)
{
	if (m_currentBufSize_Used + numBytes > m_vecBuffer.size())
	{
		size_t newSize = std::max<size_t>(m_vecBuffer.size() * 2, m_currentBufSize_Used + numBytes);
		m_vecBuffer.resize(newSize);
	}

	// do we need a buffer resize?
	if (m_currentBufSize_Used + numBytes >= m_vecBuffer.size())
	{
		NetworkLog(ELogVerbosity::LOG_DEBUG, "[%p] Doing buffer resize", this);
		m_vecBuffer.resize(m_currentBufSize_Used + numBytes);
	}

	std::copy(pBuffer, pBuffer + numBytes, m_vecBuffer.begin() + m_currentBufSize_Used);
	m_currentBufSize_Used += numBytes;

	NetworkLog(ELogVerbosity::LOG_DEBUG, "[%p] Received: %d bytes", this, numBytes);

	InvokeProgressUpdateCallback();
}

void HTTPRequest::InvokeCallbackIfComplete(CURLcode result)
{
	if (m_bIsComplete)
	{
		if (m_completionCallback != nullptr)
		{
			// Convert m_vecBuffer to std::string for m_strResponse
			std::string strResponse;
			// GeneralsX @bugfix Android port 13/12/2026 A failed transfer can leave a partial body and HTTP 200 (#108).
			// Keep HTTP status separate so callers can still handle server errors.
			if (result == CURLE_OK && !m_vecBuffer.empty() && m_currentBufSize_Used > 0)
			{
				strResponse = std::string(reinterpret_cast<const char*>(m_vecBuffer.data()), m_currentBufSize_Used);
			}
			else
			{
				strResponse.clear();
			}
			m_completionCallback(result == CURLE_OK, m_responseCode, strResponse, this);
		}
	}
}

#if defined(ARTIFICIAL_DELAY_HTTP_REQUESTS)
void HTTPRequest::SetWaitingDelay(CURLcode result)
{
	m_timeRequestComplete = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::system_clock::now().time_since_epoch()).count();
	m_pendingCURLCode = result;
}

bool HTTPRequest::InvokeDelayAction()
{
	if (m_timeRequestComplete != -1)
	{
		int64_t currTime = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::system_clock::now().time_since_epoch()).count();
		if (currTime - m_timeRequestComplete > 2000)
		{
			Threaded_SetComplete(m_pendingCURLCode);
			return true;
		}
	}

	return false;
}

#endif

void HTTPRequest::Threaded_SetComplete(CURLcode result)
{
	// store response code
	curl_easy_getinfo(m_pCURL, CURLINFO_RESPONSE_CODE, &m_responseCode);

	m_bIsComplete = true;

	// finalize the size, so we can use .size etc
	m_vecBuffer.resize(m_currentBufSize_Used);

	std::string strURIRedacted = m_strURI;

#if !_DEBUG
	size_t tokenpos = strURIRedacted.find("token:");
	if (tokenpos != -1)
	{
		std::string strReplace = "<redacted>";
		const size_t tokenLen = 32;
		strURIRedacted = strURIRedacted.replace(tokenpos + 6, tokenLen, strReplace);
	}
#endif
	// GeneralsX @feature Android port 02/10/2026 A presigned upload URL's query is its signature.
	if (!m_bAppendAuthIfPresent)
	{
		strURIRedacted = strURIRedacted.substr(0, strURIRedacted.find('?'));
	}

	std::string strResponse = std::string(reinterpret_cast<const char*>(m_vecBuffer.data()), m_currentBufSize_Used);
	NetworkLog(ELogVerbosity::LOG_RELEASE, "[%p|%s|Verb %d] Transfer is complete: %d bytes total! Curl result is %d", this, strURIRedacted.c_str(), m_httpVerb, m_currentBufSize_Used, result);

	// if we got an error, set the response code to 0

#if !_DEBUG
	// GeneralsX @bugfix Android port 02/10/2026 Search a lowered copy: the logged response
	// itself kept only its lower-cased form. Upstream 50addcd15.
	std::string strResponseLower = strResponse;
	std::transform(strResponseLower.begin(), strResponseLower.end(), strResponseLower.begin(),
		[](unsigned char c) { return std::tolower(c); });
	if (strResponseLower.find("token") != std::string::npos)
	{
		strResponse = "<redacted>";
	}
#endif

	// GeneralsX @bugfix Android port 10/07/2026 m_responseCode is now a
	// long (see HTTPRequest.h) -- %ld, not %d.
	NetworkLog(ELogVerbosity::LOG_RELEASE, "[%p|%s|Verb %d] Response was %ld - %s!", this, strURIRedacted.c_str(), m_httpVerb, m_responseCode, strResponse.c_str());

	GX_NET_TRACE("<- %s  HTTP %ld  curl=%d  %s\n", strURIRedacted.c_str(), m_responseCode, result,
		GXSnippet(GXRedactTokens(std::string(
			reinterpret_cast<const char*>(m_vecBuffer.data()), m_currentBufSize_Used)), 400).c_str());

	// trigger callback
	if (result != CURLE_OK)
	{
		// Record transport failures without the URL, headers or account data.
		fprintf(stderr, "[GX-NET] HTTP transfer failed curl=%d (%s) status=%ld bytes=%zu\n",
			(int)result, curl_easy_strerror(result), m_responseCode, m_currentBufSize_Used);
	}
	InvokeCallbackIfComplete(result);
}

void HTTPRequest::PlatformStartRequest()
{
	if (m_pCURL)
	{
		HTTPManager* pHTTPManager = static_cast<HTTPManager*>(NGMP_OnlineServicesManager::GetInstance()->GetHTTPManager());
		pHTTPManager->AddHandleToMulti(m_pCURL);

		curl_easy_setopt(m_pCURL, CURLOPT_URL, m_strURI.c_str());
		curl_easy_setopt(m_pCURL, CURLOPT_FOLLOWLOCATION, 1L);
		curl_easy_setopt(m_pCURL, CURLOPT_WRITEDATA, (void*)this);
		curl_easy_setopt(m_pCURL, CURLOPT_WRITEFUNCTION, WriteMemoryCallback);
		curl_easy_setopt(m_pCURL, CURLOPT_USERAGENT, "GeneralsOnline Client");

		
		// GeneralsX @bugfix Android port 10/07/2026 these curl options are all
		// documented as taking a `long` -- m_timeoutMS/Network_GetHTTPVersionForCurl()
		// are `int`, an implicit-conversion mismatch in a variadic call
		// (undefined behavior per C's varargs rules; the getinfo half of this
		// same mistake was the actual Online-button crash, see Connect() in
		// OnlineServices_RoomsInterface.cpp for the full explanation).
		curl_easy_setopt(m_pCURL, CURLOPT_CONNECTTIMEOUT_MS, (long)m_timeoutMS);
		curl_easy_setopt(m_pCURL, CURLOPT_TIMEOUT_MS, (long)m_timeoutMS);

		curl_easy_setopt(m_pCURL, CURLOPT_HTTP_VERSION, (long)NGMP_OnlineServicesManager::Settings.Network_GetHTTPVersionForCurl());

		if (m_protover == EIPProtocolVersion::DONT_CARE)
		{
			curl_easy_setopt(m_pCURL, CURLOPT_IPRESOLVE, CURL_IPRESOLVE_WHATEVER);
		}
		else if (m_protover == EIPProtocolVersion::FORCE_IPV4)
		{
			curl_easy_setopt(m_pCURL, CURLOPT_IPRESOLVE, CURL_IPRESOLVE_V4);
		}
		else if (m_protover == EIPProtocolVersion::FORCE_IPV6)
		{
			curl_easy_setopt(m_pCURL, CURLOPT_IPRESOLVE, CURL_IPRESOLVE_V6);
		}
		

		// Are we authenticated? attach our auth header
		NGMP_OnlineServices_AuthInterface* pAuthInterface = NGMP_OnlineServicesManager::GetInterface<NGMP_OnlineServices_AuthInterface>();
		if (pAuthInterface != nullptr && pAuthInterface->IsLoggedIn() && m_bAppendAuthIfPresent)
		{
			m_mapHeaders["Authorization"] = "Bearer " + pAuthInterface->GetAuthToken();
		}

		for (auto& kvPair : m_mapHeaders)
		{
			char szHeaderBuffer[8192] = { 0 };
			snprintf(szHeaderBuffer, sizeof(szHeaderBuffer), "%s: %s", kvPair.first.c_str(), kvPair.second.c_str());
			headers = curl_slist_append(headers, szHeaderBuffer);
		}
		curl_easy_setopt(m_pCURL, CURLOPT_HTTPHEADER, headers);

		if (m_httpVerb == EHTTPVerb::HTTP_VERB_POST || m_httpVerb == EHTTPVerb::HTTP_VERB_PUT || m_httpVerb == EHTTPVerb::HTTP_VERB_DELETE)
		{
			//if (m_strPostData.length() > 0)
			{
				//char* pEscaped = curl_easy_escape(m_pCURL, m_strPostData.c_str(), m_strPostData.length());
				if (!m_vecPostDataBuffer.empty())
				{
					curl_easy_setopt(m_pCURL, CURLOPT_POSTFIELDSIZE, (long)m_vecPostDataBuffer.size());
					curl_easy_setopt(m_pCURL, CURLOPT_POSTFIELDS, m_vecPostDataBuffer.data());
				}
				else
				{
					curl_easy_setopt(m_pCURL, CURLOPT_POSTFIELDS, m_strPostData.c_str());
				}
			}
		}

		// needed for PUT etc
		if (m_httpVerb == EHTTPVerb::HTTP_VERB_PUT)
		{
			curl_easy_setopt(m_pCURL, CURLOPT_CUSTOMREQUEST, "PUT");
		}
		else if (m_httpVerb == EHTTPVerb::HTTP_VERB_DELETE)
		{
			curl_easy_setopt(m_pCURL, CURLOPT_CUSTOMREQUEST, "DELETE");
		}

#if _DEBUG
		if (pHTTPManager->IsProxyEnabled())
		{
			curl_easy_setopt(m_pCURL, CURLOPT_PROXY, pHTTPManager->GetProxyAddress().c_str());
			curl_easy_setopt(m_pCURL, CURLOPT_PROXYPORT, (long)pHTTPManager->GetProxyPort());
		}

		curl_easy_setopt(m_pCURL, CURLOPT_SSL_VERIFYPEER, 0);
		curl_easy_setopt(m_pCURL, CURLOPT_SSL_VERIFYHOST, 0);
		curl_easy_setopt(m_pCURL, CURLOPT_VERBOSE, 1);
#else
		curl_easy_setopt(m_pCURL, CURLOPT_SSL_VERIFYPEER, 0);
		curl_easy_setopt(m_pCURL, CURLOPT_SSL_VERIFYHOST, 0);
#endif

		
	}
}
