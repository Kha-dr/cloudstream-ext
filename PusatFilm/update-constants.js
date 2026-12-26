const fs = require('fs');
const path = require('path');

const pusatFilmPath = path.join(__dirname, 'src', 'main', 'kotlin', 'com', 'pusatfilm', 'PusatFilm.kt');
const gradlePath = path.join(__dirname, 'build.gradle.kts');

const DEFAULT_DOMAIN = 'https://new1.pusatfilm21info.com';
const LANDING_URL = 'https://pusatfilm21.asia/';
const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36';

function getExistingPusatFilmDomain() {
    if (fs.existsSync(pusatFilmPath)) {
        const content = fs.readFileSync(pusatFilmPath, 'utf8');
        const match = content.match(/override\s+var\s+mainUrl\s*=\s*"([^"]+)"/);
        if (match && match[1]) return match[1];
    }
    return DEFAULT_DOMAIN;
}

async function fetchText(url, timeoutMs = 8000) {
    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), timeoutMs);
    try {
        const res = await fetch(url, {
            method: 'GET',
            redirect: 'follow',
            headers: {
                'User-Agent': USER_AGENT,
                'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
                'Accept-Language': 'id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7',
            },
            signal: controller.signal,
        });
        const text = await res.text();
        return {
            ok: res.ok,
            status: res.status,
            finalUrl: res.url,
            text,
        };
    } finally {
        clearTimeout(timeoutId);
    }
}

function looksLikePusatFilmNextApp(html) {
    if (!html || html.length < 500) return false;
    const lower = html.toLowerCase();
    // Reject Cloudflare/interstitial/block pages
    if (
        lower.includes('just a moment') ||
        lower.includes('cf-chl') ||
        lower.includes('challenge-platform') ||
        lower.includes('internet positif') ||
        lower.includes('trustpositif')
    ) {
        return false;
    }
    return (
        (lower.includes('pusatfilm') || lower.includes('__next_f')) &&
        (lower.includes('/movie') || lower.includes('/series'))
    );
}

async function discoverCandidatesFromLanding() {
    try {
        console.log(`Checking landing page for current PusatFilm links: ${LANDING_URL}`);
        const res = await fetchText(LANDING_URL, 6000);
        if (!res.ok || !res.text) return [];
        const matches = [...res.text.matchAll(/https?:\/\/[a-z0-9.-]*pusatfilm[a-z0-9.-]*(?:\.[a-z]{2,})/gi)]
            .map(m => {
                try {
                    const parsed = new URL(m[0]);
                    return `${parsed.protocol}//${parsed.hostname}`;
                } catch {
                    return null;
                }
            })
            .filter(Boolean);
        return Array.from(new Set(matches));
    } catch (e) {
        console.warn(`Could not fetch landing page ${LANDING_URL}: ${e.message}`);
        return [];
    }
}

async function getActivePusatFilmDomain() {
    const existing = getExistingPusatFilmDomain();
    const discovered = await discoverCandidatesFromLanding();

    const candidateUrls = Array.from(new Set([
        existing,
        ...discovered,
        DEFAULT_DOMAIN,
        'https://v5.pusatfilm21info.com',
        'https://v4.pusatfilm21info.com',
        'https://v3.pusatfilm21info.com',
        'https://v2.pusatfilm21info.com',
        'https://pusatfilm21info.com',
    ]));

    for (const url of candidateUrls) {
        try {
            console.log(`Checking PusatFilm domain: ${url}`);
            const res = await fetchText(url, 8000);
            if (!res.ok) {
                console.warn(`Domain ${url} returned HTTP ${res.status}`);
                continue;
            }
            if (!looksLikePusatFilmNextApp(res.text)) {
                console.warn(`Domain ${url} did not return expected PusatFilm content (finalUrl: ${res.finalUrl})`);
                continue;
            }
            const parsed = new URL(res.finalUrl);
            const activeDomain = `${parsed.protocol}//${parsed.hostname}`;
            console.log(`Found active PusatFilm domain: ${activeDomain}`);
            return activeDomain;
        } catch (e) {
            console.warn(`Failed to connect to ${url}: ${e.message}`);
        }
    }

    console.warn(`Could not reach any active PusatFilm domain. Retaining existing domain: ${existing}`);
    return existing;
}

async function updateConstants() {
    try {
        const activeDomain = await getActivePusatFilmDomain();

        if (fs.existsSync(pusatFilmPath)) {
            let content = fs.readFileSync(pusatFilmPath, 'utf8');
            const updated = content.replace(
                /(override\s+var\s+mainUrl\s*=\s*")[^"]+(")/,
                `$1${activeDomain}$2`,
            );
            if (updated !== content) {
                fs.writeFileSync(pusatFilmPath, updated, 'utf8');
                console.log(`Updated PusatFilm.kt with domain: ${activeDomain}`);
            } else {
                console.log(`PusatFilm.kt already uses domain: ${activeDomain}`);
            }
        } else {
            console.warn(`PusatFilm.kt not found at: ${pusatFilmPath}`);
        }

        if (fs.existsSync(gradlePath)) {
            let content = fs.readFileSync(gradlePath, 'utf8');
            const hostname = new URL(activeDomain).hostname;
            const iconUrl = `https://www.google.com/s2/favicons?domain=${hostname}&sz=%size%`;
            const updated = content.replace(
                /(iconUrl\s*=\s*")[^"]+(")/,
                `$1${iconUrl}$2`,
            );
            if (updated !== content) {
                fs.writeFileSync(gradlePath, updated, 'utf8');
                console.log(`Updated build.gradle.kts with iconUrl: ${iconUrl}`);
            } else {
                console.log(`build.gradle.kts already uses iconUrl: ${iconUrl}`);
            }
        } else {
            console.warn(`build.gradle.kts not found at: ${gradlePath}`);
        }
    } catch (e) {
        console.warn(`Unexpected error in updateConstants (skipping update safely): ${e.message}`);
    }
}

updateConstants();
