// tools/apple-music-login/apple_music_login_fix.js
// VOYAH H53 (monza, AAOS 11 / WebView 83) — One-Shot Apple Music 7.0.3 Login Fix
// Target: com.apple.android.music (ONLY during initial sign-in; DO NOT persist in hooks.d/)
//
// Why this is ONE-SHOT (not persistent):
//   - After sign-in succeeds, Apple Music plays music cleanly on 100% stock code without Frida.
//   - Once logged in, Apple Music's FootHill DRM maps a non-executable decoy copy of linker64
//     at a lower virtual address, which causes frida-inject-15 ptrace attach to SIGSEGV.
//   - Before sign-in, this decoy mapping is not active, so this one-shot hook attaches cleanly.
//
// Fixes applied during sign-in:
//   1. WebView 83 JS compatibility (CSP-safe):
//      - Prepends ES2021+ polyfills (crypto.randomUUID, replaceAll, Array/String.at, Object.hasOwn)
//        directly into CSP-allowed scripts from appleid.cdn-apple.com (common-header.js, home-*.js).
//      - Rewrites nullish assignment (??=) in appleid.cdn-apple.com/*.js (e.g. home-*.js).
//      - Strips Content-Length on JavaScript WebResourceResponse objects to prevent truncation.
//   2. 2FA transition fix (app-cb.js):
//      - Forces loadAppConfig / canRoute2sv sync when bootData.twoSV is present so the 2FA UI
//        renders instead of stalling on "Verifying...".
//   3. Missing Widevine DRM HAL fallback (Commerce auth):
//      - Redirects FairPlayDeviceIdentity (FPDI) signing from Full (Widevine) -> Basic (software
//        FootHill) during https://auth.itunes.apple.com sign-in on head units without Widevine.
//
// Safety:
//   - Fail-Safe Killswitch: aborts immediately if /data/local/tmp/voyah_safe_mode exists.
//   - Every hook is wrapped in try/catch to prevent host process crashes.

"use strict";

(function () {
    var TAG = "[AM-LOGIN]";

    var POLYFILL_JS =
        "(function(){" +
        "try{" +
        "if(window.__AM_POLYFILL_LOADED__)return;" +
        "window.__AM_POLYFILL_LOADED__=true;" +
        "if(typeof crypto!=='undefined'&&!crypto.randomUUID){" +
        "crypto.randomUUID=function(){" +
        "var b=new Uint8Array(16);" +
        "crypto.getRandomValues(b);" +
        "b[6]=(b[6]&0x0f)|0x40;" +
        "b[8]=(b[8]&0x3f)|0x80;" +
        "var h=[];for(var i=0;i<16;i++){h.push((b[i]+0x100).toString(16).slice(1));}" +
        "return h[0]+h[1]+h[2]+h[3]+'-'+h[4]+h[5]+'-'+h[6]+h[7]+'-'+h[8]+h[9]+'-'+h[10]+h[11]+h[12]+h[13]+h[14]+h[15];" +
        "};}" +
        "if(!String.prototype.replaceAll){" +
        "String.prototype.replaceAll=function(s,r){return this.split(s).join(r);};}" +
        "if(!Array.prototype.at){" +
        "Array.prototype.at=function(n){n=Math.trunc(n)||0;if(n<0)n+=this.length;if(n<0||n>=this.length)return undefined;return this[n];};}" +
        "if(!String.prototype.at){" +
        "String.prototype.at=function(n){n=Math.trunc(n)||0;if(n<0)n+=this.length;if(n<0||n>=this.length)return undefined;return this.charAt(n);};}" +
        "if(!Object.hasOwn){" +
        "Object.hasOwn=function(o,p){return Object.prototype.hasOwnProperty.call(o,p);};}" +
        "}catch(_){}" +
        "})();";

    function patchNullishAssignment(js) {
        var count = 0;
        if (js.indexOf("c[s]??=new Map") !== -1) {
            js = js.split("c[s]??=new Map").join("(c[s]!=null?c[s]:(c[s]=new Map))");
            count++;
        }
        var re = /([A-Za-z_$][A-Za-z0-9_$.]*(?:\[[A-Za-z0-9_$'"]+\])?)\s*\?\?=\s*([^;,}\)]+)/g;
        js = js.replace(re, function (_m, lhs, rhs) {
            count++;
            return "(" + lhs + "!=null?" + lhs + ":(" + lhs + "=" + rhs + "))";
        });
        return { text: js, count: count };
    }

    function replaceLiteral(text, target, replacement) {
        if (text.indexOf(target) === -1) {
            return { text: text, changed: false };
        }
        return { text: text.split(target).join(replacement), changed: true };
    }

    Java.perform(function () {
        // ---------------------------------------------------------------------
        // Fail-Safe Killswitch
        // ---------------------------------------------------------------------
        try {
            var JavaFile = Java.use("java.io.File");
            if (JavaFile.$new("/data/local/tmp/voyah_safe_mode").exists()) {
                console.log(TAG + " SAFE MODE ACTIVE (/data/local/tmp/voyah_safe_mode). Aborting.");
                return;
            }
        } catch (safeErr) {
            console.log(TAG + " Safe mode check error: " + safeErr);
        }

        var JavaString = Java.use("java.lang.String");

        // ---------------------------------------------------------------------
        // 1. Patch Apple ID WebView JS responses in AMSKit HTTPResponse.getBody()
        // ---------------------------------------------------------------------
        try {
            var HTTPResponse = Java.use("com.apple.mediaservices.amskit.network.HTTPResponse");
            HTTPResponse.getBody.overload().implementation = function () {
                var body = this.getBody();
                try {
                    if (body === null || body.length === 0) {
                        return body;
                    }
                    var urlObj = this.getUrl();
                    var url = urlObj ? String(urlObj.toString()) : "";

                    if (
                        url.indexOf("appleid.cdn-apple.com") !== -1 &&
                        url.indexOf(".js") !== -1
                    ) {
                        var jsText = String(JavaString.$new(body, "UTF-8"));

                        // 1a. Inject CSP-safe polyfills at the top of common-header.js
                        if (url.indexOf("common-header.js") !== -1) {
                            console.log(TAG + " Injected WebView 83 polyfills into common-header.js");
                            return JavaString.$new(POLYFILL_JS + "\n" + jsText).getBytes("UTF-8");
                        }

                        // 1b. Fix 2FA transition stall in app-cb.js (sync canRoute2sv from bootData)
                        if (url.indexOf("app-cb.js") !== -1) {
                            var appCbPatch = replaceLiteral(
                                jsText,
                                "e.stockElement.html(t),setTimeout((function(){O.a.canRoute2sv&&(",
                                'e.stockElement.html(t),setTimeout((function(){var bd=window.idms&&window.idms.app_config&&window.idms.app_config.bootData;if(!O.a.canRoute2sv&&bd&&bd.twoSV){try{window.idms.app_config.loadAppConfig({appConfig:{bootData:bd}});}catch(_){}O.a.canRoute2sv=!0;}O.a.canRoute2sv&&('
                            );
                            if (appCbPatch.changed) {
                                console.log(TAG + " Patched 2FA canRoute2sv transition in app-cb.js");
                                return JavaString.$new(appCbPatch.text).getBytes("UTF-8");
                            }
                            return body;
                        }

                        // 1c. Rewrite ES2021 nullish assignment (??=) and ensure polyfill in home-*.js
                        var res = patchNullishAssignment(jsText);
                        var finalJs = res.text;
                        var isHome = url.indexOf("home-") !== -1;

                        if (isHome) {
                            finalJs = POLYFILL_JS + "\n" + finalJs;
                        }

                        if (isHome || res.count > 0) {
                            console.log(
                                TAG +
                                    " Patched JS bundle: " +
                                    url.split("/").pop() +
                                    " (nullish_patched=" +
                                    res.count +
                                    ", polyfill=" +
                                    isHome +
                                    ")"
                            );
                            return JavaString.$new(finalJs).getBytes("UTF-8");
                        }
                    }
                } catch (err) {
                    console.log(TAG + " HTTPResponse.getBody error: " + err);
                }
                return body;
            };
            console.log(TAG + " Hooked AMSKit HTTPResponse.getBody()");
        } catch (e) {
            console.log(TAG + " Failed to hook HTTPResponse.getBody(): " + e);
        }

        // ---------------------------------------------------------------------
        // 2. Strip Content-Length on JavaScript WebResourceResponse headers
        // ---------------------------------------------------------------------
        try {
            var WebResourceResponse = Java.use("android.webkit.WebResourceResponse");
            var HashMap = Java.use("java.util.HashMap");

            WebResourceResponse.$init
                .overload(
                    "java.lang.String",
                    "java.lang.String",
                    "int",
                    "java.lang.String",
                    "java.util.Map",
                    "java.io.InputStream"
                )
                .implementation = function (mimeType, encoding, statusCode, reasonPhrase, headers, data) {
                var cleanHeaders = headers;
                try {
                    if (
                        mimeType !== null &&
                        String(mimeType).toLowerCase().indexOf("javascript") !== -1 &&
                        headers !== null
                    ) {
                        var out = HashMap.$new();
                        var keys = headers.keySet().toArray();
                        for (var i = 0; i < keys.length; i++) {
                            var k = String(keys[i]);
                            if (k.toLowerCase() === "content-length") continue;
                            out.put(keys[i], headers.get(keys[i]));
                        }
                        cleanHeaders = out;
                    }
                } catch (err) {
                    console.log(TAG + " WebResourceResponse header sanitize error: " + err);
                }
                return this.$init(mimeType, encoding, statusCode, reasonPhrase, cleanHeaders, data);
            };
            console.log(TAG + " Hooked WebResourceResponse.$init (JS Content-Length guard)");
        } catch (e) {
            console.log(TAG + " Failed to hook WebResourceResponse.$init: " + e);
        }

        // ---------------------------------------------------------------------
        // 3. Redirect FPDI Full (Widevine) -> Basic (FootHill software) for Commerce auth
        // ---------------------------------------------------------------------
        try {
            var FpdiProvider = Java.use("e7.h");
            var FpdiType = Java.use(
                "com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider$FairPlayDeviceIdentityType"
            );
            var basicType = FpdiType.Basic.value;

            FpdiProvider.sign
                .overload(
                    "[B",
                    "com.apple.mediaservices.amskit.bag.Bag",
                    "com.apple.mediaservices.amskit.AndroidBundleInfo",
                    "com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider$FairPlayDeviceIdentityType",
                    "kotlin.coroutines.Continuation"
                )
                .implementation = function (data, bag, bundleInfo, type, cont) {
                try {
                    if (type !== null && String(type.toString()) === "Full") {
                        type = basicType;
                        console.log(TAG + " Redirected FPDI signing: Full (Widevine) -> Basic (FootHill)");
                    }
                } catch (err) {
                    console.log(TAG + " FPDI redirect check error: " + err);
                }
                return this.sign(data, bag, bundleInfo, type, cont);
            };
            console.log(TAG + " Hooked FPDIProvider.sign (Full -> Basic fallback)");
        } catch (e) {
            console.log(TAG + " Failed to hook FPDIProvider.sign (e7.h): " + e);
        }

        console.log(TAG + " Ready! Open Sign In inside Apple Music and complete login + 2FA.");
    });
})();
