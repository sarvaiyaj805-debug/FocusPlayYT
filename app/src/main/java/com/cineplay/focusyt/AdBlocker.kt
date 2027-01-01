package com.cineplay.focusyt

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

object AdBlocker {

    private val BLOCKED_HOSTS = hashSetOf(
        "doubleclick.net",
        "googleads.g.doubleclick.net",
        "static.doubleclick.net",
        "ad.doubleclick.net",
        "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net",
        "googlesyndication.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.co.in",
        "ads.youtube.com",
        "ad.youtube.com",
        "s0.2mdn.net",
        "imasdk.googleapis.com",
        "fundingchoicesmessages.google.com"
    )

    private val BLOCKED_PATH_TOKENS = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking",
        "/get_midroll_info",
        "/pcs/activeview",
        "/ad_break",
        "/youtubei/v1/ad",
        "/generate_204?ad"
    )

    fun isAdUrl(uri: Uri?): Boolean {
        if (uri == null) return false
        val host = (uri.host ?: return false).lowercase(Locale.US)
        val full = uri.toString().lowercase(Locale.US)

        if (host.endsWith("googlevideo.com")) {
            return full.contains("&ctier=l") || full.contains("&oad=") || full.contains("&adformat=")
        }
        if (host.endsWith("ytimg.com") || host.endsWith("ggpht.com")) {
            return false
        }

        if (BLOCKED_HOSTS.contains(host)) return true
        for (blocked in BLOCKED_HOSTS) {
            if (host.endsWith(".$blocked")) return true
        }

        val path = (uri.path ?: "").lowercase(Locale.US)
        for (token in BLOCKED_PATH_TOKENS) {
            if (path.contains(token) || full.contains(token)) return true
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    fun buildInjectionScript(
        adBlockEnabled: Boolean,
        bgPlayEnabled: Boolean,
        hideShortsEnabled: Boolean
    ): String {
        val adFlag = if (adBlockEnabled) "true" else "false"
        val bgFlag = if (bgPlayEnabled) "true" else "false"
        val shortsFlag = if (hideShortsEnabled) "true" else "false"
        return """
            (function() {
                window.__fpAdBlock = $adFlag;
                window.__fpBgPlay = $bgFlag;
                window.__fpHideShorts = $shortsFlag;

                if (!window.__fpInstalled) {
                    window.__fpInstalled = true;
                    window.__fpWasMutedBeforeAd = false;
                    window.__fpInAd = false;
                    window.__fpLastTitle = '';
                    window.__fpLastPlaying = null;

                    // 1. Page Visibility API Spoof for Screen-Off Background Play
                    try {
                        Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                        Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true });
                        Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                        Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
                    } catch (e) {}

                    var stopVis = function(e) {
                        if (window.__fpBgPlay) {
                            e.stopImmediatePropagation();
                        }
                    };
                    document.addEventListener('visibilitychange', stopVis, true);
                    document.addEventListener('webkitvisibilitychange', stopVis, true);
                    window.addEventListener('pagehide', stopVis, true);
                    window.addEventListener('blur', stopVis, true);

                    // 2. Native control helpers
                    window.focusPlayPause = function() {
                        var v = document.querySelector('video, audio');
                        if (v) { try { v.pause(); } catch (e) {} }
                    };
                    window.focusPlayToggle = function() {
                        var v = document.querySelector('video, audio');
                        if (!v) return;
                        if (v.paused) { try { v.play(); } catch (e) {} }
                        else { try { v.pause(); } catch (e) {} }
                    };

                    // 3. Inject CSS for Ad Hiding, Promo Removal & Optional Shorts Hiding
                    var injectCss = function() {
                        var style = document.getElementById('fp-clean-css');
                        if (!style) {
                            style = document.createElement('style');
                            style.id = 'fp-clean-css';
                            (document.head || document.documentElement).appendChild(style);
                        }
                        var css = '';
                        if (window.__fpAdBlock) {
                            css += '.ytp-ad-overlay-container, .ytp-ad-module, .ytp-ad-text-overlay, .ytp-ad-image-overlay, ' +
                                   '.ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytp-pause-overlay, ' +
                                   'ytm-promoted-sparkles-web-renderer, ytm-ad-slot-renderer, ytm-companion-ad-renderer, ' +
                                   'ytmusic-mealbar-promo-renderer, ytmusic-statement-banner-renderer, ' +
                                   'tp-yt-paper-dialog ytd-mealbar-promo-renderer, .ad-created .video-ads { display: none !important; } ';
                        }
                        if (window.__fpHideShorts) {
                            css += 'ytm-reel-shelf-renderer, ytm-pivot-bar-item-renderer:has(.pivot-shorts), ' +
                                   'a[href*="/shorts/"], ytm-shorts-lockup-view-model { display: none !important; } ';
                        }
                        style.textContent = css;
                    };
                    injectCss();
                    window.__fpRefreshCss = injectCss;

                    // 4. Periodic Smart Ad-Skipper + Title/State Sync
                    setInterval(function() {
                        var v = document.querySelector('video, audio');
                        var playerEl = document.querySelector('.html5-video-player');

                        if (window.__fpAdBlock) {
                            var isAd = false;
                            if (playerEl && (playerEl.classList.contains('ad-showing') || playerEl.classList.contains('ad-interrupting'))) {
                                isAd = true;
                            }
                            if (!isAd && document.querySelector('.ytp-ad-player-overlay, .ytp-ad-text, .ytp-ad-preview-container')) {
                                isAd = true;
                            }

                            if (isAd && v) {
                                if (!window.__fpInAd) {
                                    window.__fpInAd = true;
                                    window.__fpWasMutedBeforeAd = v.muted;
                                }
                                try {
                                    v.muted = true;
                                    if (isFinite(v.duration) && v.duration > 0.5 && v.currentTime < v.duration - 0.2) {
                                        v.currentTime = v.duration - 0.1;
                                    } else {
                                        v.playbackRate = 16;
                                    }
                                } catch (e) {}
                                var skipBtns = document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-overlay-close-button, button[class*="skip"]');
                                for (var i = 0; i < skipBtns.length; i++) {
                                    try { skipBtns[i].click(); } catch (e) {}
                                }
                            } else if (window.__fpInAd && v) {
                                window.__fpInAd = false;
                                try {
                                    v.muted = window.__fpWasMutedBeforeAd;
                                    v.playbackRate = 1.0;
                                } catch (e) {}
                            }
                        }

                        // Sync title for background notification
                        var titleEl = document.querySelector('ytmusic-player-bar .title, h2.slim-video-information-title, .ytp-title-link');
                        var rawTitle = (titleEl && titleEl.textContent) ? titleEl.textContent.trim() : (document.title || '').replace(/\s*-\s*YouTube(\s*Music)?$/i, '').trim();
                        if (rawTitle && rawTitle !== 'YouTube' && rawTitle !== 'YouTube Music' && rawTitle !== window.__fpLastTitle) {
                            window.__fpLastTitle = rawTitle;
                            try { AndroidBridge.onTitle(rawTitle); } catch (e) {}
                        }

                        if (v) {
                            var playing = !v.paused && !v.ended;
                            if (playing !== window.__fpLastPlaying) {
                                window.__fpLastPlaying = playing;
                                try { AndroidBridge.onPlayStateChanged(playing); } catch (e) {}
                            }
                        }
                    }, 350);
                } else {
                    if (window.__fpRefreshCss) window.__fpRefreshCss();
                }
            })();
        """.trimIndent()
    }
}
