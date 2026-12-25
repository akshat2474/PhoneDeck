'use strict';

const { LATEST_PAGE_URL, fetchLatestRelease } = require('./_lib/latestRelease');

module.exports = async function handler(req, res) {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.setHeader('Allow', 'GET, HEAD');
    return res.status(405).send('Method not allowed');
  }

  const platform = String((req.query && req.query.platform) || '').toLowerCase();
  if (platform !== 'mac' && platform !== 'android') {
    res.setHeader('Location', LATEST_PAGE_URL);
    return res.status(302).end();
  }

  try {
    const release = await fetchLatestRelease();
    const asset = platform === 'mac' ? release.dmg : release.apk;
    const target = (asset && asset.url) || release.htmlUrl || LATEST_PAGE_URL;
    res.setHeader('Cache-Control', 'public, s-maxage=300, stale-while-revalidate=3600');
    res.setHeader('Location', target);
    return res.status(302).end();
  } catch (_) {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('Location', LATEST_PAGE_URL);
    return res.status(302).end();
  }
};
