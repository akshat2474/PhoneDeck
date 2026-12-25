'use strict';

const REPO = 'akshat2474/PhoneDeck';
const LATEST_API_URL = `https://api.github.com/repos/${REPO}/releases/latest`;
const LATEST_PAGE_URL = `https://github.com/${REPO}/releases/latest`;

function parseChecksums(text) {
  const map = new Map();
  if (!text) return map;
  for (const line of String(text).split(/\r?\n/)) {
    const match = line.trim().match(/^([a-f0-9]{64})\s+\*?([^\s`]+)$/i);
    if (match) {
      map.set(match[2], match[1].toLowerCase());
    }
  }
  return map;
}

function formatAsset(asset, checksums) {
  if (!asset) return null;
  return {
    name: asset.name,
    url: asset.browser_download_url,
    size: asset.size || 0,
    sha256: checksums.get(asset.name) || null,
  };
}

async function resolveChecksums(rel, sumsAsset, dmg, apk) {
  const fromBody = parseChecksums(rel.body);
  const hasBoth = (!dmg || fromBody.has(dmg.name)) && (!apk || fromBody.has(apk.name));
  if (hasBoth || !sumsAsset) return fromBody;

  try {
    const res = await fetch(sumsAsset.browser_download_url, {
      headers: { 'User-Agent': 'PhoneDeck-Website/1.0' },
    });
    if (!res.ok) return fromBody;
    const fromFile = parseChecksums(await res.text());
    for (const [name, hash] of fromFile) fromBody.set(name, hash);
  } catch (_) {
    // Keep any hashes parsed from release notes
  }
  return fromBody;
}

async function fetchLatestRelease() {
  const headers = {
    Accept: 'application/vnd.github+json',
    'User-Agent': 'PhoneDeck-Website/1.0',
  };
  if (process.env.GITHUB_TOKEN) {
    headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`;
  }

  const res = await fetch(LATEST_API_URL, { headers });
  if (!res.ok) {
    throw new Error(`GitHub releases API returned ${res.status}`);
  }
  const rel = await res.json();
  const assets = Array.isArray(rel.assets) ? rel.assets : [];
  const dmg = assets.find((a) => /\.dmg$/i.test(a.name)) || null;
  const apk = assets.find((a) => /\.apk$/i.test(a.name)) || null;
  const sums = assets.find((a) => /^sha256sums\.txt$/i.test(a.name)) || null;
  const checksums = await resolveChecksums(rel, sums, dmg, apk);
  const tag = rel.tag_name || 'latest';

  return {
    tag,
    version: tag.replace(/^v/i, ''),
    htmlUrl: rel.html_url || LATEST_PAGE_URL,
    publishedAt: rel.published_at || null,
    dmg: formatAsset(dmg, checksums),
    apk: formatAsset(apk, checksums),
  };
}

module.exports = {
  LATEST_PAGE_URL,
  fetchLatestRelease,
  parseChecksums,
};
