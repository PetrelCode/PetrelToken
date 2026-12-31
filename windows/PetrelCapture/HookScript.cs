namespace PetrelCapture;

/// <summary>
/// 注入到页面 main world 的采集脚本，移植自 App 的 HookScript.kt。
///
/// 与 Android 版的差异：
/// 1. 回传通道从 PetrelBridge 换成 WebView2 的 window.chrome.webview.postMessage；
/// 2. 运行期选项放在 window.__petrelOpts（由宿主通过 document-start 脚本注入并热更新）：
///    enabled 采集开关 / all 全部 fetch+XHR / redact 敏感头脱敏；
/// 3. 关键词补充了登录、鉴权相关路径（GetUserToken、GetUserInfo、passport、oauth 等），
///    便于在 PC 上直接抓 Trae 登录接口；
/// 4. XHR responseType=json 时也能拿到响应体。
/// </summary>
internal static class HookScript
{
    public static string BuildOpts(bool enabled, bool captureAll, bool redact) =>
        "window.__petrelOpts = { enabled: " + (enabled ? "true" : "false") +
        ", all: " + (captureAll ? "true" : "false") +
        ", redact: " + (redact ? "true" : "false") + " };";

    public const string Script = """
    (function () {
      if (window.__petrelInstalled) { return; }
      window.__petrelInstalled = true;

      // 关键接口：沿用 App 的关键词，并补上登录 / 鉴权相关路径
      var KEY = /(usage|credit|quota|billing|balance|plan|subscri|package|resource|consume|order|account|profile|member|entitlement|_ents|\/pay\/|login|logout|auth|token|userinfo|getuser|passport|oauth|sso|session|register|signup)/i;
      var MAX_BODY = 200000;
      var MAX_REQ = 4000;
      var SENSITIVE = /(authorization|token|cookie|secret|sign|ticket|session|x-csrf)/i;

      function opts() {
        return window.__petrelOpts || { enabled: true, all: false, redact: true };
      }

      function redact(k, v) {
        try {
          if (opts().redact !== false && SENSITIVE.test(String(k))) {
            var s = String(v);
            return '[redacted len=' + s.length + ' prefix=' + s.slice(0, 8) + ']';
          }
        } catch (e) { }
        return v;
      }

      function flattenHeaders(h) {
        var out = {};
        try {
          if (!h) { return out; }
          if (typeof h.forEach === 'function' && typeof h.get === 'function') {
            h.forEach(function (v, k) { out[k] = redact(k, v); });
          } else if (Array.isArray(h)) {
            for (var i = 0; i < h.length; i++) { out[h[i][0]] = redact(h[i][0], h[i][1]); }
          } else if (typeof h === 'object') {
            for (var k in h) {
              if (Object.prototype.hasOwnProperty.call(h, k)) { out[k] = redact(k, h[k]); }
            }
          }
        } catch (e) { }
        return out;
      }

      function clip(s, n) {
        s = (s === null || s === undefined) ? '' : String(s);
        return s.length > n ? s.slice(0, n) : s;
      }

      function parseRespHeaders(raw) {
        var out = {};
        try {
          if (!raw) { return out; }
          var lines = String(raw).split(/\r?\n/);
          for (var i = 0; i < lines.length; i++) {
            var idx = lines[i].indexOf(':');
            if (idx <= 0) { continue; }
            var k = lines[i].slice(0, idx).trim();
            var v = lines[i].slice(idx + 1).trim();
            if (k) { out[k] = redact(k, v); }
          }
        } catch (e) { }
        return out;
      }

      function post(o) {
        try {
          if (!window.chrome || !window.chrome.webview) { return; }
          window.chrome.webview.postMessage(o);
        } catch (e) { }
      }

      function interesting(u) {
        if (!u) { return false; }
        var o = opts();
        if (o.enabled === false) { return false; }
        u = String(u);
        if (u.indexOf('data:') === 0 || u.indexOf('blob:') === 0) { return false; }
        if (o.all === true) { return true; }
        return KEY.test(u);
      }

      function absUrl(u) {
        try { return new URL(String(u), location.href).href; } catch (e) { return String(u); }
      }

      var rawFetch = window.fetch;
      window.__petrelRawFetch = rawFetch;

      if (rawFetch) {
        window.fetch = function () {
          var input = arguments[0];
          var init = arguments[1] || {};
          var url = absUrl((input && input.url) ? input.url : input);
          var method = (init.method || (input && input.method) || 'GET').toUpperCase();
          var headers = flattenHeaders(init.headers || (input && input.headers));
          var reqBody = clip(init.body, MAX_REQ);
          var p = rawFetch.apply(this, arguments);
          try {
            if (interesting(url)) {
              p.then(function (resp) {
                try {
                  resp.clone().text().then(function (t) {
                    post({
                      url: String(url),
                      method: method,
                      status: resp.status,
                      headers: headers,
                      respHeaders: flattenHeaders(resp.headers),
                      reqBody: reqBody,
                      body: clip(t, MAX_BODY)
                    });
                  }).catch(function () { });
                } catch (e) { }
                return resp;
              });
            }
          } catch (e) { }
          return p;
        };
      }

      var rawOpen = XMLHttpRequest.prototype.open;
      var rawSend = XMLHttpRequest.prototype.send;
      var rawSet = XMLHttpRequest.prototype.setRequestHeader;

      XMLHttpRequest.prototype.open = function (method, url) {
        try {
          this.__pUrl = absUrl(url);
          this.__pMethod = String(method || 'GET').toUpperCase();
          this.__pH = {};
        } catch (e) { }
        return rawOpen.apply(this, arguments);
      };

      XMLHttpRequest.prototype.setRequestHeader = function (k, v) {
        try { this.__pH[k] = redact(k, v); } catch (e) { }
        return rawSet.apply(this, arguments);
      };

      XMLHttpRequest.prototype.send = function (body) {
        var self = this;
        try {
          self.__pBody = clip(body, MAX_REQ);
          self.addEventListener('load', function () {
            try {
              if (!interesting(self.__pUrl)) { return; }
              var rt = self.responseType;
              var text = null;
              if ((rt === '' || rt === 'text') && self.responseText) {
                text = self.responseText;
              } else if (rt === 'json' && self.response) {
                try { text = JSON.stringify(self.response); } catch (e) { }
              }
              if (text === null) { return; }
              post({
                url: String(self.__pUrl),
                method: self.__pMethod,
                status: self.status,
                headers: self.__pH || {},
                respHeaders: parseRespHeaders(self.getAllResponseHeaders()),
                reqBody: self.__pBody,
                body: clip(text, MAX_BODY)
              });
            } catch (e) { }
          });
        } catch (e) { }
        return rawSend.apply(this, arguments);
      };
    })();
    """;
}
