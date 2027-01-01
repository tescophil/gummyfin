/* Runs in the server's own web client before any of its scripts.
   Tells the client it is inside a native app (the same NativeShell hook the
   LG webOS app uses) and turns remote-control buttons into key events. */
(function () {
    'use strict';
    if (window.__jfwKey) { return; }

    var bridge = window.JfWrapper;
    var info = JSON.parse(bridge.getInfo());

    // The client, and plugins that look for it in storage, must agree on one device id.
    try { localStorage.setItem('_deviceId2', info.deviceId); } catch (e) { /* storage blocked */ }

    var features = [
        'exit', 'externallinks', 'htmlaudioautoplay', 'htmlvideoautoplay', 'physicalvolumecontrol',
        'displaylanguage', 'targetblank', 'screensaver', 'multiserver',
        'subtitleappearancesettings', 'subtitleburnsettings'
    ];
    if (info.tv) {
        features.splice(features.indexOf('externallinks'), 1);
    } else {
        features.push('displaymode', 'fullscreenchange', 'remotecontrol');
    }

    // hls.js feeds audio through Media Source, which often can't take Dolby in a WebView
    // even when plain playback can. Ask, so the server converts it instead of playing silence.
    function mse(type) {
        try { return !!(window.MediaSource && MediaSource.isTypeSupported(type)); } catch (e) { return false; }
    }

    function profileOptions() {
        var noHls = [];
        if (!mse('audio/mp4; codecs="ac-3"')) { noHls.push('ac3'); }
        if (!mse('audio/mp4; codecs="ec-3"')) { noHls.push('eac3'); }
        return { enableMkvProgressive: false, disableHlsVideoAudioCodecs: noHls };
    }

    window.NativeShell = {
        AppHost: {
            init: function () {
                return Promise.resolve({
                    deviceId: info.deviceId, deviceName: info.deviceName,
                    appName: info.appName, appVersion: info.appVersion
                });
            },
            appName: function () { return info.appName; },
            appVersion: function () { return info.appVersion; },
            deviceId: function () { return info.deviceId; },
            deviceName: function () { return info.deviceName; },
            exit: function () { bridge.exit(); },
            getDefaultLayout: function () { return info.tv ? 'tv' : 'mobile'; },
            getDeviceProfile: function (profileBuilder) { return profileBuilder(profileOptions()); },
            getSyncProfile: function (profileBuilder) { return profileBuilder(profileOptions()); },
            supports: function (command) {
                return !!command && features.indexOf(command.toLowerCase()) !== -1;
            },
            screen: function () { return { width: info.screenWidth, height: info.screenHeight }; }
        },
        selectServer: function () { bridge.selectServer(); },
        openUrl: function (url) { bridge.openUrl(String(url)); },
        enableFullscreen: function () { bridge.setFullscreen(true); },
        disableFullscreen: function () { bridge.setFullscreen(false); },
        getPlugins: function () { return []; },
        updateMediaSession: function () { },
        hideMediaSession: function () { }
    };

    // On a TV, use the LG layout: a 1920-wide page with the text size the client gives webOS.
    if (info.tv) {
        var style = document.createElement('style');
        style.textContent = 'html.layout-tv{font-size:27px !important}';
        document.head.appendChild(style);
    }

    /* ---------- remote control ---------- */

    // name: [key, code, keyCode], with the key codes LG TVs send
    var KEYS = {
        back: ['GoBack', '', 461],
        playpause: ['MediaPlayPause', 'MediaPlayPause', 179],
        play: ['MediaPlay', 'MediaPlay', 415],
        pause: ['Pause', 'Pause', 19],
        stop: ['MediaStop', 'MediaStop', 413],
        rewind: ['MediaRewind', 'MediaRewind', 412],
        forward: ['MediaFastForward', 'MediaFastForward', 417],
        next: ['MediaTrackNext', 'MediaTrackNext', 176],
        previous: ['MediaTrackPrevious', 'MediaTrackPrevious', 177],
        chup: ['ChannelUp', 'ChannelUp', 427],
        chdown: ['ChannelDown', 'ChannelDown', 428],
        info: ['Info', 'Info', 457],
        search: ['Find', 'Find', 170],
        red: ['ColorF0Red', 'ColorF0Red', 403],
        green: ['ColorF1Green', 'ColorF1Green', 404],
        yellow: ['ColorF2Yellow', 'ColorF2Yellow', 405],
        blue: ['ColorF3Blue', 'ColorF3Blue', 406]
    };

    function fire(type, k, repeat) {
        var e = new KeyboardEvent(type, { key: k[0], code: k[1], repeat: !!repeat, bubbles: true, cancelable: true });
        Object.defineProperty(e, 'keyCode', { get: function () { return k[2]; } });
        Object.defineProperty(e, 'which', { get: function () { return k[2]; } });
        return !(document.activeElement || document.body || document).dispatchEvent(e);
    }

    // Called by the app. Returns true if the page used the key.
    window.__jfwKey = function (name, down, repeat) {
        var k = KEYS[name];
        return k ? fire(down ? 'keydown' : 'keyup', k, repeat) : false;
    };

    window.__jfwHasNowNext = function () {
        return !!document.querySelector('script[data-nownext],script[src*="NowNext/client.js"]');
    };

    /* ---------- playback state ---------- */

    function playing(tag) {
        var list = document.querySelectorAll(tag);
        for (var i = 0; i < list.length; i++) {
            if (!list[i].paused && !list[i].ended) { return list[i]; }
        }
        return null;
    }

    // The app has been left. Stop video so a tuner or transcode isn't left running (TV), or pause it (phone).
    // Returns true if music is still playing, so the app must not suspend the page.
    window.__jfwHidden = function () {
        var video = playing('video');
        if (video) {
            if (info.tv) { fire('keydown', KEYS.stop); fire('keyup', KEYS.stop); } else { video.pause(); }
        }
        return !!playing('audio');
    };

    // The client measures the connection once an hour. A phone that comes home from mobile data would keep the low speed
    // until then, and the server would convert everything to fit it. Starting the page again makes it measure afresh;
    // that waits until nothing is open in the player and nothing is being typed.
    var moved = false;
    window.__jfwNetwork = function () { moved = true; };
    function idle() {
        var list = document.querySelectorAll('video,audio');
        for (var i = 0; i < list.length; i++) {
            if (list[i].srcObject || (list[i].getAttribute('src') && !list[i].ended)) { return false; }
        }
        return !isText(document.activeElement);
    }

    var awake = false;
    setInterval(function () {
        if (moved && idle()) { moved = false; location.reload(); return; }
        var now = !!playing('video');
        if (now !== awake) { awake = now; bridge.setKeepAwake(now); }
    }, 2000);

    // Lets OK on the remote open the on-screen keyboard in text boxes.
    function isText(el) {
        return !!el && (el.tagName === 'TEXTAREA' || (el.tagName === 'INPUT' &&
            !/^(button|checkbox|color|file|hidden|image|radio|range|reset|submit)$/i.test(el.type)));
    }
    document.addEventListener('focusin', function (e) { bridge.setEditing(isText(e.target)); }, true);
    document.addEventListener('focusout', function () { bridge.setEditing(false); }, true);
})();
