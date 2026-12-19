/*
 * DSH Mobile —— WebView 兼容垫片
 *
 * 为什么需要它
 * ------------
 * DSH 的 Web 客户端及其插件用了不少较新的 JS 特性。老一些的手机
 * 系统 WebView 没有这些全局对象，插件在**加载阶段**就会抛
 * ReferenceError，整页显示 "Failed to load plugins"。
 *
 * 实测到的真实报错（某个用户的手机）：
 *   failed to import loader entry 0873777a
 *   (@deepseek-ai/dsh-client-ui-sidebar-documentpreview): Iterator is not defined
 *
 * 那个插件的源码是：
 *   if (typeof Iterator.prototype.join !== "function")
 *       Iterator.prototype.join = function (s) { return [...this].join(s); };
 * —— 它想"缺了就补"，却忘了 `Iterator` 这个全局本身可能不存在，
 * 于是 `Iterator.prototype` 直接抛 ReferenceError。
 *
 * 各特性的最低 Chrome 版本（对照 WebView 版本）：
 *   replaceAll 85 · at 92 · hasOwn 93 · findLast 97 · structuredClone 98
 *   toSorted 110 · isWellFormed 111 · groupBy 117 · withResolvers 119
 *   fromAsync 121 · **Iterator 122** · Set 方法 122 · **URL.parse 126**
 *
 * 注入方式：由 MainActivity.shouldInterceptRequest 在返回主文档时
 * 插到 <head> 之后、**任何页面脚本之前** —— 因为 DSH 的 HTML 开头就是
 * 内联 <script>，用 onPageStarted 注入来不及。
 *
 * 全部是幂等的能力检测：现代 WebView 上这个文件什么都不做。
 */
(function () {
  'use strict';
  var g = typeof globalThis !== 'undefined' ? globalThis : window;
  var applied = [];

  function def(target, name, fn) {
    try {
      Object.defineProperty(target, name, { value: fn, writable: true, configurable: true });
    } catch (e) {
      try { target[name] = fn; } catch (e2) { /* 放弃这一项 */ }
    }
  }
  function need(expr, name, fn) {
    try { if (expr()) return; } catch (e) { /* 探测本身抛错也当作"缺" */ }
    try { fn(); applied.push(name); } catch (e) { /* 单项失败不影响整体 */ }
  }

  // ── Iterator（Chrome 122+）────────────────────────────────
  need(function () { return typeof g.Iterator !== 'undefined'; }, 'Iterator', function () {
    // %IteratorPrototype%：所有内置迭代器的原型
    var ip = Object.getPrototypeOf(Object.getPrototypeOf([][Symbol.iterator]()));
    var It = function Iterator() { throw new TypeError('Illegal constructor'); };
    It.prototype = ip;
    def(g, 'Iterator', It);
  });

  need(function () { return typeof g.Iterator !== 'undefined' && typeof g.Iterator.from === 'function'; },
    'Iterator.from', function () {
      def(g.Iterator, 'from', function (obj) {
        if (obj === null || obj === undefined) throw new TypeError('Iterator.from called on null or undefined');
        if (typeof obj[Symbol.iterator] === 'function') return obj[Symbol.iterator]();
        if (typeof obj.next === 'function') return obj;
        throw new TypeError('Iterator.from: not iterable');
      });
    });

  need(function () { return typeof g.Iterator !== 'undefined' && typeof g.Iterator.prototype.map === 'function'; },
    'Iterator.prototype helpers', function () {
      var P = g.Iterator.prototype;
      var toArr = function (it) { var a = [], i = 0; for (var v of it) { a.push(v); if (++i > 1e7) break; } return a; };
      def(P, 'toArray', function () { return toArr(this); });
      def(P, 'map', function (f) { return toArr(this).map(f).values(); });
      def(P, 'filter', function (f) { return toArr(this).filter(f).values(); });
      def(P, 'take', function (n) { return toArr(this).slice(0, n).values(); });
      def(P, 'drop', function (n) { return toArr(this).slice(n).values(); });
      def(P, 'flatMap', function (f) {
        var out = [];
        toArr(this).forEach(function (v) {
          var r = f(v);
          if (r != null && typeof r[Symbol.iterator] === 'function') { for (var x of r) out.push(x); }
          else out.push(r);
        });
        return out.values();
      });
      def(P, 'forEach', function (f) { toArr(this).forEach(function (v, i) { f(v, i); }); });
      def(P, 'reduce', function (f, init) {
        var a = toArr(this);
        return arguments.length < 2 ? a.reduce(f) : a.reduce(f, init);
      });
      def(P, 'some', function (f) { return toArr(this).some(f); });
      def(P, 'every', function (f) { return toArr(this).every(f); });
      def(P, 'find', function (f) { return toArr(this).find(f); });
      def(P, 'join', function (sep) { return toArr(this).join(sep === undefined ? ',' : sep); });
    });

  // ── AbortSignal.any（Chrome 116+）────────────────────────
  /*
   * 实测症状（一台平板）：打开「选择工作区目录」直接报
   *     AbortSignal.any is not a function
   * 目录列不出来，而且侧边栏一直显示"未连接" ——
   * 因为 DSH 客户端把 AbortSignal.any 用在了统一的请求/中断封装里，
   * 它一抛错，所有请求（包括连接层）都会失败。
   */
  need(function () { return typeof AbortSignal !== 'undefined' && typeof AbortSignal.any === 'function'; },
    'AbortSignal.any', function () {
      def(AbortSignal, 'any', function (signals) {
        var ctrl = new AbortController();
        var arr = [];
        if (signals != null && typeof signals[Symbol.iterator] === 'function') {
          for (var s of signals) arr.push(s);
        }
        for (var i = 0; i < arr.length; i++) {
          (function (sig) {
            if (!sig) return;
            if (sig.aborted) { abortWith(ctrl, sig.reason); return; }
            try {
              sig.addEventListener('abort', function () { abortWith(ctrl, sig.reason); }, { once: true });
            } catch (e) { /* 忽略非法 signal */ }
          })(arr[i]);
        }
        return ctrl.signal;
      });
    });

  // ── AbortSignal.timeout（Chrome 103+）────────────────────
  need(function () { return typeof AbortSignal !== 'undefined' && typeof AbortSignal.timeout === 'function'; },
    'AbortSignal.timeout', function () {
      def(AbortSignal, 'timeout', function (ms) {
        var ctrl = new AbortController();
        setTimeout(function () {
          var reason;
          try { reason = new DOMException('signal timed out', 'TimeoutError'); } catch (e) { reason = undefined; }
          abortWith(ctrl, reason);
        }, ms);
        return ctrl.signal;
      });
    });

  // ── AbortSignal.prototype.throwIfAborted（Chrome 100+）───
  need(function () { return typeof AbortSignal !== 'undefined'
        && typeof AbortSignal.prototype.throwIfAborted === 'function'; },
    'AbortSignal.throwIfAborted', function () {
      def(AbortSignal.prototype, 'throwIfAborted', function () {
        if (this.aborted) throw (this.reason !== undefined ? this.reason : new Error('Aborted'));
      });
    });

  /** abort(reason) 在 Chrome 98 之前不接收原因，这里做兼容。 */
  function abortWith(ctrl, reason) {
    try {
      if (reason === undefined) ctrl.abort();
      else ctrl.abort(reason);
    } catch (e) {
      try { ctrl.abort(); } catch (e2) { /* 已经 aborted */ }
    }
  }

  // ── structuredClone（Chrome 98+）────────────────────────
  need(function () { return typeof structuredClone === 'function'; }, 'structuredClone', function () {
    // 同步实现：覆盖常见类型 + 循环引用；不支持的类型按规范抛 DataCloneError
    function clone(v, seen) {
      if (v === null || typeof v !== 'object') {
        if (typeof v === 'function' || typeof v === 'symbol') {
          throw new DOMException('could not be cloned', 'DataCloneError');
        }
        return v;
      }
      if (seen.has(v)) return seen.get(v);
      var out;
      if (v instanceof Date) return new Date(v.getTime());
      if (v instanceof RegExp) return new RegExp(v.source, v.flags);
      if (v instanceof Map) {
        out = new Map(); seen.set(v, out);
        v.forEach(function (val, k) { out.set(clone(k, seen), clone(val, seen)); });
        return out;
      }
      if (v instanceof Set) {
        out = new Set(); seen.set(v, out);
        v.forEach(function (val) { out.add(clone(val, seen)); });
        return out;
      }
      if (v instanceof ArrayBuffer) return v.slice(0);
      if (ArrayBuffer.isView(v)) return new v.constructor(v.buffer.slice(0));
      if (Array.isArray(v)) {
        out = []; seen.set(v, out);
        for (var i = 0; i < v.length; i++) out[i] = clone(v[i], seen);
        return out;
      }
      out = {}; seen.set(v, out);
      for (var k in v) if (Object.prototype.hasOwnProperty.call(v, k)) out[k] = clone(v[k], seen);
      return out;
    }
    def(g, 'structuredClone', function (v) { return clone(v, new WeakMap()); });
  });

  // ── Promise.withResolvers（Chrome 119+）──────────────────
  need(function () { return typeof Promise.withResolvers === 'function'; }, 'Promise.withResolvers', function () {
    def(Promise, 'withResolvers', function () {
      var resolve, reject;
      var p = new Promise(function (res, rej) { resolve = res; reject = rej; });
      return { promise: p, resolve: resolve, reject: reject };
    });
  });

  // ── URL.parse（Chrome 126+）与 URL.canParse（Chrome 120+）──
  /*
   * 实测真机事故（Android 13 / Chrome 104 WebView）：
   * DSH 0.2.2 的 MarkdownText 链接/图片渲染器（Fp）以及 file-actions / plugin-market
   * 无保护直接调用 URL.canParse(i)。Chrome 104 缺此方法，首次渲染含链接/文件路径的回复即抛
   * TypeError，被 SlotErrorBoundary 捕获并永久 abdicate `conversation.chat.node` 的
   * `assistant` 条目，导致后续所有助手正文全部空白（工具卡片与「已完成」行仍正常）。
   */
  need(function () { return typeof URL !== 'undefined' && typeof URL.parse === 'function'; }, 'URL.parse', function () {
    def(URL, 'parse', function (url, base) {
      try { return base === undefined ? new URL(url) : new URL(url, base); } catch (e) { return null; }
    });
  });

  need(function () { return typeof URL !== 'undefined' && typeof URL.canParse === 'function'; }, 'URL.canParse', function () {
    def(URL, 'canParse', function (url, base) {
      try {
        if (base === undefined) new URL(url);
        else new URL(url, base);
        return true;
      } catch (e) { return false; }
    });
  });

  // ── Promise.try（Chrome 128+）────────────────────────────
  need(function () { return typeof Promise.try === 'function'; }, 'Promise.try', function () {
    def(Promise, 'try', function (fn) {
      var args = Array.prototype.slice.call(arguments, 1);
      return new Promise(function (resolve) { resolve(fn.apply(undefined, args)); });
    });
  });

  // ── RegExp.escape（Chrome 136+）──────────────────────────
  need(function () { return typeof RegExp.escape === 'function'; }, 'RegExp.escape', function () {
    def(RegExp, 'escape', function (s) {
      if (typeof s !== 'string') throw new TypeError('RegExp.escape requires a string');
      return s.replace(/[\\^$.*+?()[\]{}|/]/g, '\\$&');
    });
  });

  // ── Element.prototype.checkVisibility（Chrome 105+）──────
  need(function () {
    return typeof Element !== 'undefined' && typeof Element.prototype.checkVisibility === 'function';
  }, 'Element.checkVisibility', function () {
    def(Element.prototype, 'checkVisibility', function () {
      if (!this.isConnected) return false;
      try {
        var cs = getComputedStyle(this);
        if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse') return false;
        return this.getClientRects().length > 0;
      } catch (e) { return true; }
    });
  });

  // ── Object.hasOwn（Chrome 93+，顺手）─────────────────────
  need(function () { return typeof Object.hasOwn === 'function'; }, 'Object.hasOwn', function () {
    def(Object, 'hasOwn', function (o, p) { return Object.prototype.hasOwnProperty.call(o, p); });
  });

  // ── String.prototype.replaceAll（Chrome 85+）─────────────
  need(function () { return typeof String.prototype.replaceAll === 'function'; }, 'String.replaceAll', function () {
    def(String.prototype, 'replaceAll', function (find, rep) {
      if (find instanceof RegExp) {
        if (!find.global) throw new TypeError('replaceAll must be called with a global RegExp');
        return this.replace(find, rep);
      }
      var esc = String(find).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      return this.replace(new RegExp(esc, 'g'), rep);
    });
  });

  // ── String.prototype.at / Array.prototype.at（Chrome 92+）─
  function atFn(n) {
    n = Math.trunc(n) || 0;
    if (n < 0) n += this.length;
    return (n < 0 || n >= this.length) ? undefined : this[n];
  }
  need(function () { return typeof String.prototype.at === 'function'; }, 'String.at', function () {
    def(String.prototype, 'at', atFn);
  });
  need(function () { return typeof Array.prototype.at === 'function'; }, 'Array.at', function () {
    def(Array.prototype, 'at', atFn);
  });

  // ── findLast / findLastIndex（Chrome 97+）────────────────
  need(function () { return typeof Array.prototype.findLast === 'function'; }, 'Array.findLast', function () {
    def(Array.prototype, 'findLast', function (f, thisArg) {
      for (var i = this.length - 1; i >= 0; i--) if (f.call(thisArg, this[i], i, this)) return this[i];
      return undefined;
    });
    def(Array.prototype, 'findLastIndex', function (f, thisArg) {
      for (var i = this.length - 1; i >= 0; i--) if (f.call(thisArg, this[i], i, this)) return i;
      return -1;
    });
  });

  // ── 非破坏性数组方法（Chrome 110+）───────────────────────
  need(function () { return typeof Array.prototype.toSorted === 'function'; }, 'Array.toSorted', function () {
    def(Array.prototype, 'toSorted', function (c) { return Array.prototype.slice.call(this).sort(c); });
    def(Array.prototype, 'toReversed', function () { return Array.prototype.slice.call(this).reverse(); });
    def(Array.prototype, 'toSpliced', function () {
      var a = Array.prototype.slice.call(this);
      a.splice.apply(a, arguments);
      return a;
    });
    def(Array.prototype, 'with', function (i, v) {
      var a = Array.prototype.slice.call(this);
      var idx = Math.trunc(i) || 0;
      if (idx < 0) idx += a.length;
      if (idx < 0 || idx >= a.length) throw new RangeError('Invalid index');
      a[idx] = v;
      return a;
    });
  });

  // ── String.prototype.isWellFormed / toWellFormed（Chrome 111+）
  need(function () { return typeof String.prototype.isWellFormed === 'function'; }, 'String.isWellFormed', function () {
    def(String.prototype, 'isWellFormed', function () {
      // 粗略实现：孤立代理项即视为不合法
      return !/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(^|[^\uD800-\uDBFF])[\uDC00-\uDFFF]/.test(this);
    });
    def(String.prototype, 'toWellFormed', function () {
      return this.replace(/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(^|[^\uD800-\uDBFF])([\uDC00-\uDFFF])/g,
        function (m, pre, lone) { return lone ? (pre || '') + '\uFFFD' : '\uFFFD'; });
    });
  });

  // ── Object.groupBy / Map.groupBy（Chrome 117+）───────────
  need(function () { return typeof Object.groupBy === 'function'; }, 'Object.groupBy', function () {
    def(Object, 'groupBy', function (items, cb) {
      var out = Object.create(null), i = 0;
      for (var v of items) {
        var k = cb(v, i++);
        (out[k] || (out[k] = [])).push(v);
      }
      return out;
    });
    def(Map, 'groupBy', function (items, cb) {
      var out = new Map(), i = 0;
      for (var v of items) {
        var k = cb(v, i++);
        if (!out.has(k)) out.set(k, []);
        out.get(k).push(v);
      }
      return out;
    });
  });

  // ── Array.fromAsync（Chrome 121+）────────────────────────
  need(function () { return typeof Array.fromAsync === 'function'; }, 'Array.fromAsync', function () {
    def(Array, 'fromAsync', function (items, mapFn, thisArg) {
      return (async function () {
        var out = [], i = 0, v;
        if (items != null && typeof items[Symbol.asyncIterator] === 'function') {
          for await (v of items) out.push(mapFn ? await mapFn.call(thisArg, v, i++) : v);
        } else if (items != null && typeof items[Symbol.iterator] === 'function') {
          for (v of items) out.push(mapFn ? await mapFn.call(thisArg, v, i++) : v);
        } else if (items != null && typeof items.then === 'function') {
          var arr = await items;
          for (v of arr) out.push(mapFn ? await mapFn.call(thisArg, v, i++) : v);
        }
        return out;
      })();
    });
  });

  // ── Set 集合运算（Chrome 122+）───────────────────────────
  need(function () { return typeof Set.prototype.union === 'function'; }, 'Set methods', function () {
    var S = Set.prototype;
    def(S, 'union', function (o) { var r = new Set(this); for (var v of o) r.add(v); return r; });
    def(S, 'intersection', function (o) { var r = new Set(); for (var v of o) if (this.has(v)) r.add(v); return r; });
    def(S, 'difference', function (o) { var r = new Set(this); for (var v of o) r.delete(v); return r; });
    def(S, 'symmetricDifference', function (o) {
      var r = new Set(this);
      for (var v of o) { if (this.has(v)) r.delete(v); else r.add(v); }
      return r;
    });
    def(S, 'isSubsetOf', function (o) { for (var v of this) if (!o.has(v)) return false; return true; });
    def(S, 'isSupersetOf', function (o) { for (var v of o) if (!this.has(v)) return false; return true; });
    def(S, 'isDisjointFrom', function (o) { for (var v of this) if (o.has(v)) return false; return true; });
  });

  // ── HTMLElement Popover API（Chrome 114+，DSH 0.3.0 primitives 使用）──
  need(function () {
    return typeof HTMLElement !== 'undefined' && typeof HTMLElement.prototype.showPopover === 'function';
  }, 'HTMLElement.popover', function () {
    def(HTMLElement.prototype, 'showPopover', function () {
      try {
        this.setAttribute('data-dsh-popover-open', '1');
        if (this.style && this.style.display === 'none') this.style.display = '';
      } catch (e) {}
    });
    def(HTMLElement.prototype, 'hidePopover', function () {
      try {
        this.removeAttribute('data-dsh-popover-open');
      } catch (e) {}
    });
    def(HTMLElement.prototype, 'togglePopover', function (force) {
      var open = this.hasAttribute('data-dsh-popover-open');
      var next = force === undefined ? !open : !!force;
      if (next) this.showPopover(); else this.hidePopover();
      return next;
    });
  });

  // ── DSH 0.3.0 原生能力桥接：Notification / Clipboard / Share / AudioContext ──
  // 1) Web Notification API -> Android 系统通知
  // 注意：Android System WebView（Chromium）默认自带一个空壳 window.Notification（permission 恒为 'denied' 且 new Notification 无反应），
  // 因此不能只判断 typeof g.Notification !== 'undefined'，必须以 __tdshBridge 标记无条件替换为真正的安卓原生通知桥！
  need(function () { return !!(g.Notification && g.Notification.__tdshBridge); }, 'Notification(AndroidBridge)', function () {
    if (!g.DshAndroid || typeof g.DshAndroid.showNotification !== 'function') return;
    var permWaiters = [];
    g.__tdshOnNotifPermission = function (status) {
      var st = (status === 'granted' || status === 'denied' || status === 'default') ? status : 'default';
      var list = permWaiters.splice(0, permWaiters.length);
      for (var i = 0; i < list.length; i++) {
        try { list[i](st); } catch (e) {}
      }
    };
    function AndroidNotification(title, options) {
      options = options || {};
      this.title = String(title == null ? '' : title);
      this.body = String(options.body == null ? '' : options.body);
      this.tag = String(options.tag == null ? '' : options.tag);
      this.icon = String(options.icon == null ? '' : options.icon);
      this.data = options.data !== undefined ? options.data : null;
      this.silent = !!options.silent;
      this.dir = options.dir || 'auto';
      this.lang = options.lang || '';
      this.timestamp = typeof options.timestamp === 'number' ? options.timestamp : Date.now();
      this.onclick = null;
      this.onclose = null;
      this.onerror = null;
      this.onshow = null;
      this._listeners = {};
      this._notifId = '';
      var self = this;
      var emit = function (type, detail) {
        try {
          var ev = { type: type, target: self, currentTarget: self, detail: detail };
          var prop = self['on' + type];
          if (typeof prop === 'function') prop.call(self, ev);
          var arr = self._listeners[type];
          if (arr && arr.length) {
            var copy = arr.slice();
            for (var i = 0; i < copy.length; i++) {
              try {
                if (typeof copy[i] === 'function') copy[i].call(self, ev);
                else if (copy[i] && typeof copy[i].handleEvent === 'function') copy[i].handleEvent(ev);
              } catch (e) {}
            }
          }
        } catch (e) {}
      };
      try {
        var res = g.DshAndroid.showNotification(this.title, this.body, this.tag);
        if (typeof res === 'string' && res.indexOf('OK') === 0) {
          if (res.indexOf('OK:') === 0) this._notifId = res.slice(3);
          setTimeout(function () { emit('show'); }, 0);
        } else {
          var errMsg = String(res || 'notification failed');
          setTimeout(function () { emit('error', new Error(errMsg)); }, 0);
        }
      } catch (e) {
        setTimeout(function () { emit('error', e); }, 0);
      }
    }
    AndroidNotification.prototype.addEventListener = function (type, fn) {
      if (!type || !fn) return;
      if (!this._listeners[type]) this._listeners[type] = [];
      if (this._listeners[type].indexOf(fn) < 0) this._listeners[type].push(fn);
    };
    AndroidNotification.prototype.removeEventListener = function (type, fn) {
      var arr = this._listeners[type];
      if (!arr) return;
      var i = arr.indexOf(fn);
      if (i >= 0) arr.splice(i, 1);
    };
    AndroidNotification.prototype.dispatchEvent = function (ev) {
      if (!ev || !ev.type) return false;
      var prop = this['on' + ev.type];
      if (typeof prop === 'function') { try { prop.call(this, ev); } catch (e) {} }
      var arr = this._listeners[ev.type];
      if (arr) {
        for (var i = 0; i < arr.length; i++) {
          try {
            if (typeof arr[i] === 'function') arr[i].call(this, ev);
            else if (arr[i] && typeof arr[i].handleEvent === 'function') arr[i].handleEvent(ev);
          } catch (e) {}
        }
      }
      return true;
    };
    AndroidNotification.prototype.close = function () {
      try {
        if (g.DshAndroid && typeof g.DshAndroid.cancelNotification === 'function') {
          g.DshAndroid.cancelNotification(this._notifId || this.tag || '');
        }
      } catch (e) {}
      try {
        var ev = { type: 'close', target: this, currentTarget: this };
        if (typeof this.onclose === 'function') this.onclose(ev);
      } catch (e) {}
    };
    AndroidNotification.__tdshBridge = true;
    AndroidNotification.maxActions = 0;
    Object.defineProperty(AndroidNotification, 'permission', {
      get: function () {
        try {
          return (g.DshAndroid && typeof g.DshAndroid.notificationPermission === 'function')
            ? String(g.DshAndroid.notificationPermission() || 'granted')
            : 'granted';
        } catch (e) { return 'granted'; }
      },
      configurable: true
    });
    AndroidNotification.requestPermission = function (cb) {
      var p = new Promise(function (resolve) {
        var cur = AndroidNotification.permission;
        if (cur === 'granted') { resolve('granted'); return; }
        var settled = false;
        var finish = function (st) {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          resolve(st);
        };
        var timer = setTimeout(function () { finish(AndroidNotification.permission); }, 15000);
        permWaiters.push(finish);
        try {
          if (g.DshAndroid && typeof g.DshAndroid.requestNotificationPermission === 'function') {
            var immediate = String(g.DshAndroid.requestNotificationPermission() || '');
            if (immediate === 'granted') finish('granted');
          } else {
            finish('granted');
          }
        } catch (e) {
          finish(AndroidNotification.permission);
        }
      });
      if (typeof cb === 'function') p.then(cb);
      return p;
    };
    def(g, 'Notification', AndroidNotification);
  });

  // Android WebView 可注册 Service Worker，但通常缺少通知方法。只补本机页面缺失的能力。
  // 使用作用域和 tag 替换同名通知。Android 通知栏不保存会话数据或审批内容作为标识。
  (function () {
    var bridge = g.DshAndroid, reg = g.ServiceWorkerRegistration;
    if (!bridge || !reg || !reg.prototype || typeof bridge.showWorkerNotification !== 'function' ||
        !g.location || !/^(127\.0\.0\.1|localhost|\[::1\])$/.test(g.location.hostname)) return;
    var proto = reg.prototype;
    if (typeof proto.showNotification === 'function') return;
    var notes = new Map(), serial = 0;
    function scopeOf(registration) {
      var scope = String(registration.scope || '');
      if (scope.indexOf(g.location.origin + '/') !== 0) throw new Error('Invalid notification scope');
      return scope;
    }
    function listActive() {
      if (!notes.size) return;
      var active = JSON.parse(String(bridge.activeWorkerKeys(JSON.stringify(Array.from(notes.keys())))));
      if (Array.isArray(active)) {
        notes.forEach(function (item, key) {
          if (active.indexOf(key) < 0 && Date.now() - item.at > 1500) notes.delete(key);
        });
      }
    }
    def(proto, 'showNotification', function (title, options) {
      var registration = this, opts = options || {};
      return Promise.resolve().then(function () {
        var scope = scopeOf(registration);
        var tag = String(opts.tag == null ? '' : opts.tag);
        var key = JSON.stringify([scope, tag, tag ? null : Date.now() + '-' + (++serial)]);
        var note = { title: String(title), body: String(opts.body || ''), tag: tag,
          data: opts.data, silent: !!opts.silent, close: function () {
            var current = notes.get(key);
            if (!current || current.note !== note) return;
            bridge.closeWorkerNotification(key);
            notes.delete(key);
          } };
        if (notes.size >= 48) listActive();
        if (notes.size >= 96 && !notes.has(key)) throw new Error('Too many active notifications');
        var result = String(bridge.showWorkerNotification(note.title, note.body, key, note.silent));
        if (result.indexOf('OK:') !== 0) throw new Error(result || 'Notification failed');
        notes.set(key, {scope: scope, note: note, at: Date.now()});
      });
    });
    def(proto, 'getNotifications', function (filter) {
      var registration = this;
      return Promise.resolve().then(function () {
        var scope = scopeOf(registration), result = [];
        listActive();
        notes.forEach(function (item) {
          if (item.scope === scope && (!filter || !filter.tag || filter.tag === item.note.tag))
            result.push(item.note);
        });
        return result;
      });
    });
  })();

  // 2) Clipboard writeText 兜底 -> DshAndroid.copyText（解决 http://127.0.0.1 下远程登录链接/代码复制拒权）
  try {
    if (typeof navigator !== 'undefined' && g.DshAndroid && typeof g.DshAndroid.copyText === 'function') {
      var fallbackCopy = function (text) {
        var res = g.DshAndroid.copyText(String(text == null ? '' : text));
        if (typeof res === 'string' && res.indexOf('OK') === 0) return Promise.resolve();
        return Promise.reject(new Error(res || 'copyText failed'));
      };
      if (!navigator.clipboard) {
        fallbackCopy.__dshFallback = true;
        def(navigator, 'clipboard', { writeText: fallbackCopy });
        applied.push('navigator.clipboard(AndroidBridge)');
      } else if (typeof navigator.clipboard.writeText === 'function' && !navigator.clipboard.writeText.__dshFallback) {
        var origWriteText = navigator.clipboard.writeText.bind(navigator.clipboard);
        var wrappedWriteText = function (text) {
          try {
            var p = origWriteText(text);
            if (p && typeof p.catch === 'function') {
              return p.catch(function () { return fallbackCopy(text); });
            }
            return Promise.resolve(p);
          } catch (e) {
            return fallbackCopy(text);
          }
        };
        wrappedWriteText.__dshFallback = true;
        def(navigator.clipboard, 'writeText', wrappedWriteText);
        applied.push('clipboard.writeText.fallback');
      }
    }
  } catch (e) { /* 忽略 */ }

  // 3) Web Share API -> Android 系统分享面板（含 http://127.0.0.1 下原生 share 拒权兜底）
  try {
    if (typeof navigator !== 'undefined' && g.DshAndroid && typeof g.DshAndroid.shareText === 'function') {
      var bridgeShare = function (data) {
        data = data || {};
        var res = g.DshAndroid.shareText(
          String(data.title || ''),
          String(data.text || ''),
          String(data.url || '')
        );
        return (typeof res === 'string' && res.indexOf('OK') === 0)
          ? Promise.resolve()
          : Promise.reject(new Error(res || 'share failed'));
      };
      if (typeof navigator.share !== 'function') {
        bridgeShare.__dshShareBridge = true;
        def(navigator, 'canShare', function (data) {
          return !!(data && (data.text || data.url || data.title));
        });
        def(navigator, 'share', bridgeShare);
        applied.push('navigator.share(AndroidBridge)');
      } else if (!navigator.share.__dshShareBridge) {
        var origShare = navigator.share.bind(navigator);
        var wrappedShare = function (data) {
          try {
            var p = origShare(data);
            if (p && typeof p.catch === 'function') {
              return p.catch(function (err) {
                if (err && err.name === 'AbortError') return Promise.reject(err);
                return bridgeShare(data);
              });
            }
            return Promise.resolve(p);
          } catch (e) {
            return bridgeShare(data);
          }
        };
        wrappedShare.__dshShareBridge = true;
        def(navigator, 'share', wrappedShare);
        applied.push('navigator.share.fallback');
      }
    }
  } catch (e) { /* 忽略 */ }

  // 4) AudioContext 自动唤醒（保障 0.3.0 官方朗读 / 语音输入在异步 RPC 后立即发声不卡 suspended）
  try {
    var NativeAC = g.AudioContext || g.webkitAudioContext;
    if (typeof NativeAC === 'function' && !NativeAC.__dshAutoResume) {
      var WrappedAC = function AudioContext(opts) {
        var ctx = arguments.length ? new NativeAC(opts) : new NativeAC();
        try {
          if (ctx && ctx.state === 'suspended' && typeof ctx.resume === 'function') {
            ctx.resume().catch(function () {});
          }
        } catch (e) {}
        return ctx;
      };
      WrappedAC.prototype = NativeAC.prototype;
      WrappedAC.__dshAutoResume = true;
      try { Object.setPrototypeOf(WrappedAC, NativeAC); } catch (e) {}
      def(g, 'AudioContext', WrappedAC);
      if (g.webkitAudioContext) def(g, 'webkitAudioContext', WrappedAC);
      applied.push('AudioContext.autoResume');
    }
  } catch (e) { /* 忽略 */ }

  // 记录一下，方便从 DevTools 侧确认垫片生效、以及到底是哪个 WebView
  try {
    g.__dshWebCompat = { applied: applied, ua: navigator.userAgent };
  } catch (e) { /* 忽略 */ }
})();
