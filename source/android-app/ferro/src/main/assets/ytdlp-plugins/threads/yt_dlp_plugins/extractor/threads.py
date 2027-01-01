import re

from yt_dlp.extractor.instagram import InstagramBaseIE
from yt_dlp.utils import ExtractorError, parse_duration
from yt_dlp.utils.traversal import traverse_obj


class ThreadsIE(InstagramBaseIE):
    IE_NAME = 'threads'
    _VALID_URL = r'https?://(?:www\.)?threads\.(?:com|net)/(?:@[^/?#]+/post|t)/(?P<id>[\w-]+)'

    def _extract_product_media(self, product_media):
        info = super()._extract_product_media(product_media)
        if not info.get('duration'):
            info['duration'] = parse_duration(self._search_regex(
                r'mediaPresentationDuration="([^"]+)"',
                traverse_obj(product_media, ('video_dash_manifest', {str})) or '',
                'duration', default=None))
        return info

    def _real_extract(self, url):
        video_id = self._match_id(url)
        webpage = self._download_webpage(url, video_id)

        # The page has no <video> element; post data is server-rendered as Relay JSON.
        # Related posts share the same shape, so match on the shortcode
        media = None
        for data in re.findall(r'<script type="application/json"[^>]*\bdata-sjs[^>]*>(.+?)</script>', webpage):
            if video_id not in data:
                continue
            media = traverse_obj(self._parse_json(data, video_id, fatal=False), (
                'require', ..., ..., ..., '__bbox', 'require', ..., ..., ..., '__bbox', 'result',
                lambda _, v: v['media']['code'] == video_id and 'video_versions' in v['media'], 'media', any))
            if media:
                break
        if not media:
            self.raise_login_required('Unable to find post data; the post may be private or unavailable')

        info = self._extract_product(media, video_id, get_comments=False)
        if info.get('_type') == 'playlist':
            info['entries'] = [entry for entry in info['entries'] if entry.get('formats')]
            if not info['entries']:
                raise ExtractorError('There is no video in this post', expected=True)
        elif not info.get('formats'):
            raise ExtractorError('There is no video in this post', expected=True)
        return info
