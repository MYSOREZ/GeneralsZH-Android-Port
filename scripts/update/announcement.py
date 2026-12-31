#!/usr/bin/env python3
"""Update only the launcher announcement in a verified OTA channel checkout."""

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
from urllib.parse import urlsplit


def localized(value):
    if isinstance(value, str) and value.strip():
        return value.strip()
    if isinstance(value, dict) and 'en' in value and all(
            isinstance(t, str) and t.strip() for t in value.values()):
        return value
    raise ValueError("Supply text or a translation map with an English fallback")


def announcement():
    mode = os.environ.get('NEWS_MODE', 'file')
    if mode == 'remove':
        return None
    if mode == 'file':
        news = json.loads(Path('update/announcement.json').read_text(encoding='utf-8'))
    elif mode == 'message':
        news = {'title': os.environ.get('NEWS_TITLE') or 'GeneralsX',
                'message': os.environ['NEWS_MESSAGE'], 'url': os.environ.get('NEWS_URL', '')}
    else:
        raise ValueError('Unknown publication mode')
    popup = {'title': localized(news['title']),
             'blocks': [{'type': 'text', 'text': localized(news['message'])}]}
    url = news.get('url', '').strip()
    if url:
        parsed = urlsplit(url)
        if not url.startswith('https://') or not parsed.hostname or parsed.username is not None:
            raise ValueError('Use a public HTTPS link')
        popup['buttons'] = [{'label': parsed.hostname, 'url': url}]
    return popup


def publish(directory, channel):
    manifest_path = directory / 'manifest.json'
    manifest = json.loads(manifest_path.read_bytes())
    original = manifest['support']
    base = f'https://raw.githubusercontent.com/MYSOREZ/GeneralsZH-Android-Port/{channel}/support/'
    name = original['sha256'][:16] + '.json'
    if original['url'] != base + name:
        raise ValueError('Unexpected support URL')
    data = (directory / 'support' / name).read_bytes()
    if hashlib.sha256(data).hexdigest() != original['sha256']:
        raise ValueError('Support file does not match the manifest')
    card = json.loads(data)
    previous = card.pop('popup', None)
    if previous:
        previous.pop('id', None)
    popup = announcement()
    if previous == popup:
        print('Announcement already current')
        return
    manifest['serial'] += 1
    if popup:
        popup['id'] = 'news-' + channel + '-' + str(manifest['serial'])
        card['popup'] = popup
    payload = (json.dumps(card, ensure_ascii=False, indent=2) + '\n').encode()
    if len(payload) > 256 * 1024:
        raise ValueError('Announcement exceeds the launcher download limit')
    digest = hashlib.sha256(payload).hexdigest()
    filename = digest[:16] + '.json'
    (directory / 'support' / filename).write_bytes(payload)
    manifest['support'] = {'sha256': digest, 'size': len(payload), 'url': base + filename}
    manifest['published'] = datetime.datetime.now(datetime.timezone.utc).date().isoformat()
    manifest['note'] = 'Launcher announcement' if popup else 'Announcement withdrawn'
    manifest_path.write_text(json.dumps(manifest, indent=2, sort_keys=True) + '\n', encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    parser.add_argument('channel', choices=['updates', 'updates-test'])
    args = parser.parse_args()
    publish(args.directory, args.channel)
