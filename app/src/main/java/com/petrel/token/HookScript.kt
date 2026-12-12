package com.petrel.token

/**
 * 注入到页面 main world 的采集脚本。
 *
 * 设计要点：
 * 1. `__petrelInstalled` 幂等守卫，document-start 与 onPageStarted 双注入不会重复挂载。
 * 2. 同时 patch `fetch` 与 `XMLHttpRequest`。
 * 3. 除响应体外，还记录 method / 请求头 / 请求体 —— 用于判断认证方式（Cookie 还是签名头）。
 * 4. 敏感头（authorization / token / cookie / sign...）脱敏，只保留长度和前缀，
 *    既能判断"有没有这个头"，又不会把凭据带出设备。
 * 5. 保留原始 fetch 到 `__petrelRawFetch`，供探测脚本绕过钩子使用。
 */
internal const val HOOK_SCRIPT: String = """
(function () {
  if (window.__petrelInstalled) { return; }
  window.__petrelInstalled = true;

  // trae 的接口名不像 codebuddy 那样统一，额外补了 entitlement / _ents / /pay/
  var KEY = /(usage|credit|quota|billing|balance|plan|subscri|package|resource|consume|order|account|profile|member|entitlement|_ents|\/pay\/)/i;
  var MAX_BODY = 200000;
  var MAX_REQ = 4000;
  var SENSITIVE = /(authorization|token|cookie|secret|sign|ticket|session|x-csrf)/i;

  function redact(k, v) {
    try {
      if (SENSITIVE.test(String(k))) {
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

  function post(o) {
    try {
      if (!window.PetrelBridge) { return; }
      window.PetrelBridge.postMessage(JSON.stringify(o));
    } catch (e) { }
  }

  function interesting(u) {
    if (!u) { return false; }
    u = String(u);
    if (u.indexOf('data:') === 0 || u.indexOf('blob:') === 0) { return false; }
    return KEY.test(u);
  }

  var rawFetch = window.fetch;
  window.__petrelRawFetch = rawFetch;

  if (rawFetch) {
    window.fetch = function () {
      var input = arguments[0];
      var init = arguments[1] || {};
      var url = (input && input.url) ? input.url : input;
      var method = (init.method || (input && input.method) || 'GET').toUpperCase();
      var headers = flattenHeaders(init.headers || (input && input.headers));
      var reqBody = clip(init.body, MAX_REQ);
      var p = rawFetch.apply(this, arguments);
      try {
        if (interesting(url)) {
          p.then(function (resp) {
            try {
              resp.clone().text().then(function (t) {
                try {
                  if (String(url).indexOf('get-user-request-usage') >= 0) {
                    window.__petrelLastUsageReq = { url: String(url), method: method, body: reqBody };
                  }
                } catch (e) { }
                post({
                  url: String(url),
                  method: method,
                  status: resp.status,
                  headers: JSON.stringify(headers),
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
      this.__pUrl = url;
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
          if ((rt === '' || rt === 'text') && self.responseText) {
            post({
              url: String(self.__pUrl),
              method: self.__pMethod,
              status: self.status,
              headers: JSON.stringify(self.__pH || {}),
              reqBody: self.__pBody,
              body: clip(self.responseText, MAX_BODY)
            });
          }
        } catch (e) { }
      });
    } catch (e) { }
    return rawSend.apply(this, arguments);
  };
})();
"""
