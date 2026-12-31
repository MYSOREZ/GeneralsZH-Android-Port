# PLAN-032. Decouple the account screen from Generals Online

## First release

Restore sign-in for #114 on the existing Android-to-Android matchmaking path. Retest a complete match on two Android devices after the new sign-in succeeds. Keep the existing cross-play switch off. The first APK must replace the old LoginCode and CheckLogin flow in the launcher and update the game client to use the current session and lobby interfaces.

The service team's permission for Android matches is the starting point. The implementation still needs the Android OAuth client parameters, the supported browser return or device-code flow, and the game-session request and response contract. Use the published issuer and a standard OAuth implementation with the client parameters supplied for Android. Store session credentials privately and exclude them from diagnostics.

## Boundaries for future updates

- Keep the launcher responsible for rendering account state, opening the browser and receiving its result. Give the login provider a versioned interface for starting, cancelling, resuming and completing sign-in. Keep engine lobby and matchmaking calls behind a separate adapter.
- Use the existing signed settings for operational values that both shipped adapters understand, such as approved service mirrors and timeouts. Validate a profile before activation. Keep the last working profile if the fetched settings are incompatible, and report a required APK update when the service requires a new browser flow or Android integration.
- Use the existing engine update channel for compatible engine changes. Version the session data passed from the launcher to the engine. Check compatibility before handing off credentials. Extend OTA coverage for the original Generals libraries only after an APK knows how to load their updates.
- Keep the platform selector and Rooms work in PLAN-031. Rooms can provide an independent route when Generals Online is unavailable.

## Check the Android OAuth registration

The issuer publishes a device authorization endpoint. Use the smoke test with the public Android client ID and scopes supplied by the service operator. If the server issues a code, complete the sign-in at the official verification URL. The smoke test confirms token issuance without displaying or saving the token. Game-session exchange requires a separate integration test.

```sh
python3 scripts/qa/smoke/test-generals-online-device-login.py --client-id '<android-client-id>' --scopes '<approved scopes>'
```

As of 2026-12-20, the device endpoint returns HTTP 401 `invalid_client` for `android`, `gen_online_30hz`, and `gen_online_60hz`. The discovery document does not advertise a client registration endpoint.

## Legacy adapter

The launcher now opens the browser and polls an attempt returned by its login provider. The legacy provider constructs the code request and poll payload. It tries the alternate API if the preferred API fails to issue a code, and polls the issuing API first.

The signed manifest can set `config.online_legacy_primary_host` to `api.playgenerals.online` or `api-ru.playgenerals.online`. The app uses the normal host order if the setting is absent, invalid, or the cached manifest fails verification. This setting becomes available after installing an APK that contains the adapter. It changes the preference between the two legacy API hosts for launcher login, session renewal, and diagnostics. The browser flow and the game server settings retain their existing configuration.

## Verification

Exercise cancelled and expired sign-in, session renewal, launcher restart during sign-in, a failed mirror, incompatible settings, and launch with an older installed engine. Confirm that account diagnostics contain neither tokens nor authorization codes. Verify the signed settings change on the test channel before publishing operational changes to the release channel.
