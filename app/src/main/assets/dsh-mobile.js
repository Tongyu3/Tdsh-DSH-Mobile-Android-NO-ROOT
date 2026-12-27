// R5.1 · Mobile UI 1.0.16. Only the Mobile UI plugin supplies this lexical binding. The APK's
// standalone injection keeps the classic UI, including when it runs first.
(function (ctx) {
  if (!ctx || window.__tdshSettings6) return;
  var root = document.documentElement, key = 'dsh-mobile-ui.settings.layout';
  var classic = false, active, frame, failed, style, watch;
  try { classic = localStorage.getItem(key) === 'classic'; } catch (_) {}
  function el(tag, cls, label) {
    var node = document.createElement(tag);
    node.className = cls;
    if (tag === 'button') node.type = 'button';
    if (label) node.textContent = label;
    return node;
  }
  function flag(node, name, value) {
    if (value == null) node.removeAttribute(name);
    else if (node.getAttribute(name) !== value) node.setAttribute(name, value);
  }
  function isLocal(b) { return b.matches('[data-dsh-appsettings],[data-dsh-phoneperm]'); }
  function connect(dialog, nav, list, title, header, panel, previous) {
    var seats = [title,nav,list,header,panel], names = ['title','nav','list','header','panel'];
    var restoreFrame = 0;
    // Some extensions apply horizontal tab styles directly to the host list.
    // Keep the directory vertical and restore the original properties in classic mode.
    var fixes = [], layout = {'display':'flex','flex-direction':'column','flex-wrap':'nowrap',
      'overflow-x':'hidden','overflow-y':'auto','min-height':'0','flex-grow':'1','flex-basis':'0px'};
    function alignList() {
      Object.keys(layout).forEach(function (name) {
        var css=list.style, value=css.getPropertyValue(name), priority=css.getPropertyPriority(name);
        if (value===layout[name] && priority==='important') return;
        if (!fixes.some(function (f) { return f[0]===name; })) fixes.push([name,value,priority]);
        css.setProperty(name,layout[name],'important');
      });
      list.scrollLeft=nav.scrollLeft=dialog.scrollLeft=0;
    }
    function restoreList() {
      while (fixes.length) {
        var f=fixes.pop(), css=list.style;
        if (css.getPropertyValue(f[0])===layout[f[0]] && css.getPropertyPriority(f[0])==='important')
          css.setProperty(f[0],f[1],f[2]);
      }
    }
    var pluginTitle = el('div','td6-plugin-title'), pluginName = el('span','td6-name');
    pluginTitle.setAttribute('role','heading');
    pluginTitle.setAttribute('aria-level','2');
    pluginTitle.appendChild(pluginName);
    pluginTitle.appendChild(el('span','td6-badge','插件'));
    var kernelLabel = 'Tdsh';
    try {
      var info = JSON.parse(window.DshAndroid.getKernelCapabilities());
      if (info.installedKernel) kernelLabel = 'DSH ' + info.installedKernel;
    } catch (_) { /* standalone browser has no Android bridge */ }
    var buttons = [], heads = [], last, detail = false, saved = 0;
    var search = el('input','td6-search'), bar = el('div','td6-bar');
    var reset = el('button','td6-mode','新版布局'), toggle = el('button','td6-mode','切换到经典版');
    var footer = el('div','td6-footer'); footer.appendChild(toggle);
    var back = el('button','td6-back','设置'), empty = el('div','td6-empty','没有匹配的设置或插件');
    search.type = 'search';
    search.placeholder = '搜索设置或插件';
    search.setAttribute('aria-label', search.placeholder);
    empty.setAttribute('role','status');
    bar.appendChild(search);
    back.setAttribute('aria-label','返回设置目录');
    ['常用设置','插件设置','Tdsh'].forEach(function (name, i) {
      var h = el('div','td6-group',name);
      h.style.order = String(i * 2);
      h.setAttribute('role','heading'); h.setAttribute('aria-level','2');
      heads.push(h);
    });
    function tag(b, value) {
      flag(b,'data-td6-row',value);
      flag(b,'data-td-kernel',value === 'launch' ? kernelLabel : null);
      flag(b,'data-td6-edge',null);
    }
    function view(show, focus) {
      detail = show;
      var narrow = dialog.clientWidth < 720;
      flag(dialog,'data-td6',narrow ? (show ? 'detail' : 'list') : 'wide');
      flag(root,'data-dsh-view',narrow && show ? 'detail' : 'list');
      cancelAnimationFrame(restoreFrame);
      if (focus && narrow) (show ? back : last && last.isConnected && last.offsetWidth ? last : search).focus({preventScroll:true});
      // SettingsRoot scrolls a focused cell into view. Restore *after* that handler.
      if (!show || !narrow) {
        alignList();
        if (!show) list.scrollTop = saved;
        restoreFrame=requestAnimationFrame(function () {
          if (!classic && dialog.isConnected) {
            alignList();
            if (!show) list.scrollTop = saved;
          }
        });
      }
    }
    function render() {
      if (classic) return;
      var q = search.value.trim().toLowerCase(), groups = [[],[],[]], entries = [];
      try {
        if (ctx.slots) entries = ctx.slots.entries('settings.section').map(function (e) { return e.options; })
          .sort(function (a,b) { return (a.order || 0) - (b.order || 0); });
      } catch (_) { /* old hosts expose labels only */ }
      buttons = Array.prototype.filter.call(list.children,function (n) { return n.tagName === 'BUTTON'; });
      if (!buttons.length || buttons.some(function(b){return !b.textContent.trim();})) throw Error('unsupported settings');
      if (entries.length !== buttons.filter(function(b){return !isLocal(b);}).length) entries = [];
      var index = 0, count = 0, plugin = '';
      buttons.forEach(function (b) {
        var label = b.textContent.trim(), local = isLocal(b);
        var entry = local ? null : entries[index++];
        var general = entry ? /^(account|general|models|agent-presets|remote-connection|archived-sessions)$/.test(entry.id)
          : /^(账号与余额|账户与余额|通用设置|模型|Agent\s*预设|远程连接|已归档会话|Account( & Balance)?|General( Settings)?|Models|Agent Presets|Remote Connection|Archived Sessions)$/i.test(label);
        var i = local ? 2 : general ? 0 : 1;
        if (i === 1 && b.getAttribute('aria-current') === 'true') plugin = label;
        if (q && (label+' '+heads[i].textContent).toLowerCase().indexOf(q) < 0) tag(b,'hide');
        else if (b.hasAttribute('data-dsh-appsettings') && b.children.length >= 2) {
          tag(b,'launch'); count++;
        } else { tag(b,String(i)); groups[i].push(b); count++; }
      });
      groups.forEach(function (group,i) {
        heads[i].hidden = !group.length;
        if (!group.length) return;
        flag(group[0],'data-td6-edge',group.length === 1 ? 'both' : 'top');
        if (group.length > 1) flag(group[group.length-1],'data-td6-edge','bottom');
      });
      empty.hidden = !!count;
      // Only fill a missing title. All fields and save handlers stay with their owner.
      var ownHeading = panel.querySelector('h1,h2,[role=heading]:not(.td6-plugin-title)');
      if (plugin && !(ownHeading && ownHeading.textContent.trim() === plugin)) {
        if (pluginName.textContent !== plugin) pluginName.textContent = plugin;
        // Keep plugin-owned :first-child, :only-child and percentage heights intact.
        if (pluginTitle.parentNode !== dialog) dialog.appendChild(pluginTitle);
      } else pluginTitle.remove();
      if (last && !list.contains(last)) { last = null; view(false,false); }
    }
    function select(e) {
      var b = e.target.closest('button');
      if (classic || !b || b === toggle || !list.contains(b)) return;
      last = b; saved = list.scrollTop;
      if (isLocal(b)) { view(false,false); return; }
      if (b.getAttribute('aria-current') !== 'true') panel.scrollTop=panel.scrollLeft=0;
      view(true,true);
    }
    function markFileButton() {
      var action = header.querySelector('div button');
      if (action && action.textContent.trim() === '打开配置文件') flag(action,'data-td6-file','');
    }
    function clear() {
      cancelAnimationFrame(restoreFrame);
      restoreList();
      seats.forEach(function (node) { flag(node,'data-td6-part',null); });
      var file = dialog.querySelector('[data-td6-file]');
      if (file) file.removeAttribute('data-td6-file');
      [bar,back,reset,empty,footer,pluginTitle].concat(heads).forEach(function (n) { n.remove(); });
      buttons.forEach(function (b) { tag(b,null); });
      flag(dialog,'data-td6',null);
      flag(root,'data-dsh-view','list');
    }
    function mount() {
      clear();
      if (classic) { title.appendChild(reset); return; }
      seats.forEach(function (node,i) { flag(node,'data-td6-part',names[i]); });
      markFileButton();
      nav.insertBefore(bar,list); title.insertBefore(back,title.firstChild);
      heads.forEach(function (h) { list.appendChild(h); });
      list.appendChild(empty); list.appendChild(footer);
      render();
      var current = list.querySelector('button[aria-current="true"]');
      var first = buttons.filter(function(b){return !isLocal(b);})[0];
      if (previous) {
        search.value=previous.query; saved=previous.top; last=current; detail=previous.detail;
        previous=null; render();
      } else if (current && current !== first && !last) { last=current; detail=true; }
      view(detail,false);
      if (getComputedStyle(bar).display !== 'flex') throw Error('styles blocked');
    }
    function guarded(fn) {
      try { fn(); } catch (_) { failed = dialog; detach(); active = null; }
    }
    function switchLayout() {
      if (!classic) saved=list.scrollTop;
      classic = !classic;
      try { localStorage.setItem(key,classic ? 'classic' : 'directory'); } catch (_) {}
      guarded(mount);
    }
    reset.onclick = toggle.onclick = switchLayout;
    back.onclick = function () { view(false,true); };
    search.oninput = function () { saved=0; list.scrollTop=0; guarded(render); };
    var rows = new MutationObserver(function (changes) {
      if (classic) return;
      guarded(function () {
        render();
        if (changes.some(function(c){return c.attributeName==='aria-current';})) {
          var b = list.querySelector('button[aria-current="true"]');
          if (b && b !== last && !isLocal(b)) { last=b; saved=list.scrollTop; view(true,false); }
        }
      });
    });
    var actions = new MutationObserver(function () { if (!classic) markFileButton(); });
    actions.observe(header,{childList:true,subtree:true,characterData:true});
    var structure = new MutationObserver(schedule);
    structure.observe(dialog,{childList:true});
    structure.observe(nav,{childList:true});
    var content = new MutationObserver(function () { if (!classic) guarded(render); });
    content.observe(panel,{childList:true});
    rows.observe(list,{childList:true,subtree:true,characterData:true,attributes:true,attributeFilter:['aria-current']});
    list.addEventListener('click',select,true);
    function resize() { if (!classic) { if (!detail) saved=list.scrollTop; view(detail,false); } }
    window.addEventListener('resize',resize);
    function detach() {
      actions.disconnect(); rows.disconnect(); structure.disconnect(); content.disconnect();
      list.removeEventListener('click',select,true);
      window.removeEventListener('resize',resize);
      clear();
    }
    guarded(mount);
    if (failed === dialog) return null;
    return { dialog:dialog, detach:detach, intact:function () {
      return nav.parentElement===dialog && list.parentElement===nav && title.parentElement===dialog &&
        header.parentElement===dialog && panel.parentElement===dialog;
    }, state:function () {
      return {query:search.value,top:detail ? saved : list.scrollTop,detail:detail};
    }, back:function () {
      if (classic || !dialog.isConnected || dialog.getAttribute('data-td6') !== 'detail') return false;
      view(false,true); return true;
    }};
  }
  function sync() {
    frame = 0;
    var d = document.querySelector('[role="dialog"][data-shortcut-modal="settings"]');
    var previous=null;
    if (active && active.dialog === d) {
      if (active.intact()) return;
      previous=active.state();
    }
    // React can remove a section and mount its successor on a later frame.
    // Keep observing the dialog until the replacement nodes are ready.
    if (active && active.dialog!==d) { active.detach(); active=null; }
    if (!d) { failed=null; return; }
    if (d === failed) return;
    var nav=d.querySelector(':scope > nav'), title=document.getElementById(d.getAttribute('aria-labelledby'));
    var cell=nav && nav.querySelector(':scope > div > button[aria-current="true"]');
    var header=nav && nav.nextElementSibling, panel=header && header.nextElementSibling;
    if (!cell || !title || title.parentElement!==d || !panel || panel.tagName!=='DIV' || panel.classList.contains('td6-plugin-title') ||
        !header.querySelector(':scope > button')) return;
    if (active) { active.detach(); active=null; }
    try { active=connect(d,nav,cell.parentElement,title,header,panel,previous); }
    catch (_) { failed=d; d.removeAttribute('data-td6'); }
  }
  function schedule() { if (!frame) frame=requestAnimationFrame(sync); }
  function dispose() {
    if (frame) cancelAnimationFrame(frame);
    if (watch) watch.disconnect();
    if (active) active.detach();
    if (style) style.remove();
    delete window.__tdshSettings6;
  }
  try {
    style=el('style','td6-style');
    style.textContent = `/* Mobile UI · approved v3 palette; keep DSH's original controls and focus handling. */
[role=dialog][data-shortcut-modal=settings] .td6-mode,
[role=dialog][data-shortcut-modal=settings] .td6-back {
  border:0;background:none;color:var(--dsw-alias-label-secondary,#63718a);
  padding:0 6px;min-height:40px;font-family:inherit;font-size:13px;font-weight:500;line-height:1.3;white-space:nowrap;cursor:pointer;vertical-align:middle;
}
[role=dialog][data-shortcut-modal=settings]:not([data-td6]) .td6-mode{margin:-9px 0 -9px 4px;padding:0 3px;min-height:36px;font-size:12px}
@ {
  --td-bg:#f6f7fa;--td-fg:#161c28;--td-sub:#657185;--td-weak:#94a0b2;--td-card:#fff;--td-line:#e8ebf1;
  --td-accent:#315ecb;--td-tint:#eaf0ff;--td-green:#00866c;--td-mint:#e4f6f1;--td-soft:#f0f3f8;
  color:var(--td-fg);background:var(--td-bg)!important;display:grid!important;
  font-family:"Microsoft YaHei UI","Microsoft YaHei",system-ui,sans-serif;
  grid-template-rows:auto minmax(0,1fr)!important;
  grid-template-columns:minmax(0,1fr) auto!important;
  grid-template-areas:"title header" "nav nav"!important;
}
html body[data-ds-dark-theme] [role=dialog][data-shortcut-modal=settings][data-td6]:not([hidden]) {
  --td-bg:#0b1019;--td-fg:#f1f6ff;--td-sub:#a7bbd5;--td-weak:#8d9fb8;--td-card:#151d2b;--td-line:#242e3e;
  --td-accent:#b5d4ff;--td-tint:#233b5a;--td-green:#65e2c4;--td-mint:#182f39;--td-soft:#1e293b;
}
@[data-td6=wide]{width:min(960px,96vw);border-radius:26px;grid-template-columns:clamp(252px,32%,320px) minmax(0,1fr)!important;grid-template-areas:"title header" "nav plugin" "nav options"!important;grid-template-rows:auto auto minmax(0,1fr)!important}
@[data-td6=detail]{grid-template-areas:"title header" "plugin plugin" "options options"!important;grid-template-rows:auto auto minmax(0,1fr)!important}
@ > [data-td6-part=title],@ > [data-td6-part=header]{background:var(--td-bg)!important}
@ > [data-td6-part=title]{grid-area:title!important;display:flex;align-items:center;min-height:74px;box-sizing:border-box;color:var(--td-fg);font:700 25px/1.3 "Microsoft YaHei UI",system-ui,sans-serif;letter-spacing:-.6px;padding:16px 0 11px 22px!important}
@ > [data-td6-part=header]{grid-area:header!important;display:flex;align-items:center;gap:8px;padding:16px 17px 11px 4px!important;height:auto!important;box-sizing:border-box}
@ > [data-td6-part=header] > button{color:var(--td-fg);width:40px;height:42px}
@ > [data-td6-part=header] > button svg{width:18px;height:18px}
@ [data-td6-file]{display:flex;align-items:center;min-height:42px;gap:6px;color:var(--td-sub);font-size:0;padding:0 6px;background:none;border:0;box-shadow:none}
@ [data-td6-file] > *{display:none}
@ [data-td6-file]::before{content:"";width:17px;height:17px;background:currentColor;-webkit-mask:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' stroke='black' stroke-width='1.75' stroke-linecap='round' stroke-linejoin='round' fill='none'%3E%3Cpath d='M5 2h9l5 5v15H5zM13 2v6h6M9 12h6M9 16h5'/%3E%3C/svg%3E") center / contain no-repeat;}
@ [data-td6-file]::after{content:"配置文件";font-size:13px}
@[data-td6=list] > .td6-plugin-title{display:none!important}
@[data-td6=wide] > .td6-plugin-title{padding-inline:31px}
@ > .td6-plugin-title{grid-area:plugin;min-width:0;max-height:22vh;overflow:auto;box-sizing:border-box;background:var(--td-bg);display:flex;align-items:center;gap:10px;padding:5px 21px 14px;font:650 25px/1.25 "Microsoft YaHei UI",system-ui,sans-serif;color:var(--td-fg);letter-spacing:-.6px}
@ .td6-name{min-width:0;overflow-wrap:anywhere}
@ .td6-badge{flex:none;font:500 11px/14px system-ui;background:var(--td-tint);color:var(--td-accent);border-radius:7px;letter-spacing:0;padding:4px 8px}
@ > [data-td6-part=panel]{background:var(--td-bg)!important;grid-area:options!important;min-height:0!important;min-width:0!important;width:100%!important;max-width:100%!important;box-sizing:border-box!important;overflow:auto!important;overscroll-behavior:contain;padding:0 18px 24px!important}
@ > [data-td6-part=panel] > :not(style):not(script){min-width:0;max-width:100%;box-sizing:border-box;overflow-wrap:anywhere}
@ > [data-td6-part=panel] img,@ > [data-td6-part=panel] iframe,@ > [data-td6-part=panel] video{max-width:100%;box-sizing:border-box}
/* Workbench project rows reserve a hover-only action column even on small screens.
   Keep the real controls, including disabled states, outside the text column. */
@[data-td6=detail] > [data-td6-part=panel] .pptw.w-page:not(.ppt-in-project) > .w-page-header{flex-direction:column;align-items:stretch;gap:10px;padding:12px}
@[data-td6=detail] > [data-td6-part=panel] .pptw.w-page:not(.ppt-in-project) .w-header-actions{min-width:0;flex-wrap:wrap;gap:6px}
@[data-td6=detail] > [data-td6-part=panel] .pptw.w-page .w-header-actions > .w-button{max-width:100%;height:auto;min-height:36px;white-space:normal}
@[data-td6=detail] > [data-td6-part=panel] .dshw.w-page .w-row.dsh-row{flex-direction:column;align-items:stretch;min-width:0}
@[data-td6=detail] > [data-td6-part=panel] .dshw.w-page .w-row > .w-row-button{width:100%;max-width:100%;box-sizing:border-box;flex:none;padding:12px;white-space:normal}
@[data-td6=detail] > [data-td6-part=panel] .dshw.w-page .w-row > .dsh-row-actions{display:flex;flex-wrap:wrap;gap:6px;padding:0 12px 12px;opacity:1!important;translate:none!important;pointer-events:auto!important}
@[data-td6=detail] > [data-td6-part=panel] .dshw.w-page .w-row > .dsh-row-actions > button{flex:1 1 auto;min-height:36px;max-width:100%}
@[data-td6=wide] > [data-td6-part=panel]{padding:0 28px 25px!important}
@[data-td6=list] > [data-td6-part=panel],@[data-td6=detail] > nav,@:not([data-td6=detail]) .td6-back{display:none!important}
@[data-td6=detail] > [data-td6-part=title]{font-size:0;padding-left:10px!important}
@ .td6-back{display:flex;align-items:center;gap:2px;color:var(--td-accent);font-size:15px}
@ .td6-back::before{content:"";width:22px;height:22px;background:currentColor;-webkit-mask:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' stroke='black' stroke-width='1.75' stroke-linecap='round' stroke-linejoin='round' fill='none'%3E%3Cpath d='M15 5l-7 7 7 7'/%3E%3C/svg%3E") center / contain no-repeat;}
@ > nav{grid-area:nav!important;min-width:0!important;max-height:none!important;width:100%!important;display:flex!important;min-height:0!important;flex-direction:column!important;padding:0!important;overflow:hidden!important;background:var(--td-bg);-webkit-tap-highlight-color:transparent}
@[data-td6=wide] > nav{border-right:1px solid var(--td-line)}
@ .td6-bar{display:flex;align-items:center;gap:8px;padding:0 13px;margin:0 18px;flex:none;background:var(--td-card);height:44px;border:1px solid var(--td-line);border-radius:13px;box-sizing:border-box;color:var(--td-sub)}
@ .td6-bar::before{content:"";flex:none;width:20px;height:20px;background:currentColor;-webkit-mask:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' stroke='black' stroke-width='1.75' stroke-linecap='round' stroke-linejoin='round' fill='none'%3E%3Cpath d='M18 10a8 8 0 1 1-16 0 8 8 0 0 1 16 0M16 16l5 5'/%3E%3C/svg%3E") center / contain no-repeat;}
@ .td6-bar:focus-within{border-color:var(--td-accent)}
@ .td6-search{box-sizing:border-box;min-width:0;width:100%;height:100%;padding:0 2px;color:var(--td-fg);font-family:inherit;font-size:14px;border:0;outline:none;background:transparent}
@ .td6-search::placeholder{color:var(--td-weak)}
@ > nav > [data-td6-part=list]{display:flex!important;width:100%!important;min-width:0;flex:1 1 0px;flex-direction:column!important;gap:0!important;overflow-y:auto!important;overflow-x:hidden!important;min-height:0;box-sizing:border-box;padding:0 18px 22px!important;overscroll-behavior:contain}
@ .td6-group{margin:21px 4px 8px;color:var(--td-sub);font-size:13px;font-weight:500;line-height:17px;flex:none}
@ .td6-empty{text-align:center;color:var(--td-sub);margin-top:42px;order:6}
@ .td6-footer{order:7;display:flex;justify-content:center;flex:none}
@ > nav .td6-footer .td6-mode{display:flex;justify-content:center!important;min-width:0!important;flex:0 0 auto!important;align-items:center;gap:6px;align-self:center;font:inherit;font-size:12px;color:var(--td-sub);margin:8px auto 0;flex:none}
@ > nav .td6-mode::before{content:"";width:15px;height:15px;background:currentColor;-webkit-mask:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' stroke='black' stroke-width='1.75' stroke-linecap='round' stroke-linejoin='round' fill='none'%3E%3Cpath d='M3 8.5L6.5 5V12L3 8.5ZM6.5 8.5H21M21 15.5L17.5 12V19L21 15.5ZM17.5 15.5H3'/%3E%3C/svg%3E") center / contain no-repeat;}
@ > nav [data-td6-row]{display:flex!important;position:relative;align-items:center;justify-content:flex-start!important;gap:12px;min-height:58px;height:auto;box-sizing:border-box;width:100%;min-width:0!important;flex:0 0 auto!important;padding:11px 14px!important;border:1px solid var(--td-line);border-width:0 1px;border-radius:0;color:var(--td-fg);background:var(--td-card);font-family:inherit;font-weight:500;font-size:15px;overflow:hidden}
@[data-td6=wide] > nav [data-td6-row]{font-size:14px;gap:9px;padding:10px 12px!important}
@ [data-td6-row="0"]{order:1}
@ [data-td6-row="1"]{order:3}
@ [data-td6-row="2"]{order:5}
@ > nav [data-td6-row=hide],@ .td6-group[hidden],@ .td6-empty[hidden]{display:none!important}
@ > nav [data-td6-edge=top],@ > nav [data-td6-edge=both]{border-top-width:1px;border-top-left-radius:18px;border-top-right-radius:18px}
@ > nav [data-td6-edge=bottom],@ > nav [data-td6-edge=both]{border-bottom-width:1px;border-bottom-left-radius:18px;border-bottom-right-radius:18px}
@ [data-td6-row]:not([data-td6-row=launch]):not([data-td6-edge=both]):not([data-td6-edge=top])::before{content:"";position:absolute;left:60px;right:15px;top:0;height:1px;background:var(--td-line)}
@ [data-td6-row] > span:first-child{display:grid;place-items:center;flex:0 0 33px;height:33px;border-radius:10px;color:var(--td-sub);background:var(--td-soft)}
@ [data-td6-row="1"] > span:first-child{color:var(--td-green);background:var(--td-mint)}
@ [data-td6-row="2"] > span:first-child{color:var(--td-accent);background:var(--td-tint)}
@ [data-td6-row] > span:first-child svg{width:19px;height:19px}
@ [data-td6-row] > span:last-child{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;text-align:start}
@ [data-td6-row]::after{content:"";flex:none;width:16px;height:16px;background:var(--td-weak);margin-left:auto;-webkit-mask:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' stroke='black' stroke-width='1.75' stroke-linecap='round' stroke-linejoin='round' fill='none'%3E%3Cpath d='M9 5l7 7-7 7'/%3E%3C/svg%3E") center / contain no-repeat;}
@ [data-td6-row]:active,@[data-td6=wide] [data-td6-row][aria-current=true]{background:var(--td-tint);color:var(--td-accent)}
@ > nav button:focus-visible,@ .td6-back:focus-visible{outline:2px solid var(--td-accent);outline-offset:-2px}
/* The original local action remains the only click target. Its planet is decorative. */
@ > nav [data-td6-row=launch]{
  order:-1;min-height:112px;margin-top:16px;border-radius:20px;border:1px solid #35547e;
  color:#f1f7ff;isolation:isolate;text-align:left;position:relative;
  background:radial-gradient(ellipse at 82% 0%,#2c5286 0%,transparent 63%),linear-gradient(128deg,#1c3457,#11213a 75%,#253d64);
  box-shadow:0 5px 14px #07193214;
}
@ > nav [data-td6-row=launch]::before{
  content:"";position:absolute;top:0;right:0;bottom:0;left:0;z-index:-1;opacity:.85;
  background:radial-gradient(circle at 56% 24%,#89b9ec 1px,transparent 1.5px),radial-gradient(circle at 94% 26%,#97cafa 1px,transparent 1.5px),radial-gradient(circle at 64% 78%,#87bcfa 1px,transparent 1.5px),radial-gradient(circle at 69% 10%,#effaff 1px,transparent 1.5px);
}
@ > nav [data-td6-row=launch]::after{
  content:attr(data-td-kernel);color:#bad6fa;position:absolute;left:18px;bottom:15px;font-size:12px;font-weight:400;
  width:auto;height:auto;background:none;-webkit-mask:none;
}
@ [data-td6-row=launch] > span:first-child{
  position:absolute;right:12%;top:17px;width:74px;height:74px;border-radius:50%!important;corner-shape:round!important;overflow:visible;
  background:radial-gradient(ellipse at 56% 2%,#e8f7ff,#7fbcff 20%,#3f79c6 42%,#163764 68%,#09162b 94%);
  box-shadow:inset 0 -1px 1px #8ab5ee66,0 6px 25px #020d2066;
}
@ [data-td6-row=launch] > span:first-child svg{display:none}
@ [data-td6-row=launch] > span:first-child::before{background:radial-gradient(circle at 13% 83%,#fff 2px,transparent 3px)}
@ [data-td6-row=launch] > span:first-child::before,@ [data-td6-row=launch] > span:first-child::after{
  content:"";position:absolute;width:148px;height:38px;corner-shape:round!important;border:1px solid #93caff5c;border-top-color:transparent;border-bottom-color:#b7daff;border-radius:50%;transform:rotate(-25deg);
}
@ [data-td6-row=launch] > span:first-child::after{width:164px;height:54px;opacity:.45;transform:rotate(-26deg)}
@ [data-td6-row=launch] > span:last-child{font-size:20px;font-weight:650;letter-spacing:-.35px;line-height:28px;color:#fff;margin-left:3px;padding-bottom:22px}
@ [data-td6-row=launch] > span:last-child::before{content:"Tdsh";display:block;font-size:12px;line-height:17px;color:#85f1d8;font-weight:550;margin-bottom:4px;letter-spacing:.4px}
@ [data-td6-row=launch] > span:last-child::after{content:"›";padding-left:7px;font-weight:400;color:#c5ddff}
@ [data-td6-row=launch]:active{filter:brightness(1.12)}
@[data-td6=wide] [data-td6-row=launch] > span:first-child{width:60px;height:60px;top:24px}
@[data-td6=wide] [data-td6-row=launch] > span:last-child{font-size:17px}
@[data-td6=wide] > nav [data-td6-row=launch]{padding-left:14px!important}
@ [data-td6-row="0"] > span:first-child{color:var(--td-accent)}
@ > nav [data-td6-row]:not([data-td6-row=launch]){font-weight:500}
@media (prefers-reduced-motion:no-preference){
  @[data-td6=detail] > [data-td6-part=panel],@[data-td6=list] > nav{animation:td6-reveal .18s ease-out}
}
@keyframes td6-reveal{from{opacity:.45;transform:translateX(10px)}to{opacity:1;transform:none}}`.replace(/@(?!media|keyframes)/g, 'html body [role=dialog][data-shortcut-modal=settings][data-td6]:not([hidden]):not([data-td6=off])');
    document.head.appendChild(style);
    window.__tdshSettings6 = {back:function () { return active && active.back(); }};
    watch=new MutationObserver(schedule);
    // SettingsRoot portals its overlay directly into body. No transcript observer.
    watch.observe(document.body,{childList:true});
    if (typeof ctx.on === 'function') { try { ctx.on('dispose',dispose); } catch (_) {} }
    schedule();
  } catch (_) { dispose(); }
})(typeof tdshMobilePluginContext !== 'undefined' ? tdshMobilePluginContext : null);


// DSH Mobile —— 手机窄屏设置页改造补丁
//
// 背景：DSH 的设置弹窗是「左分类 + 右内容」两栏布局，固定 312px 宽，
// 其中左栏占 188px（60%），右栏只剩 124px，导致中文被挤成一字一行。
//
// 改造目标（用户要求）：
//   1. 弹窗改为全屏；
//   2. 分类与内容改为「列表 → 详情」两态切换：点分类进全屏详情，详情里有返回；
//   3. 内容区获得整屏宽度，文字正常横排。
//
// 实现方式：由 App 在页面加载后注入，完全不动容器里 DSH 的任何文件，
// 所以 DSH 升级后依然有效（选择器只依赖结构，不依赖 CSS Module 的哈希类名）。
(function () {
  var W = window;
  /*
   * 「已激活」标记（2026-11-26）。
   *
   * 本文件现在有**两条投递路径**：① dsh-mobile-ui 插件（DSH 的客户端模块系统，
   * 启动图自动加载，随插件更新）；② App 在 onPageFinished 里的兜底注入。
   * 两条路都执行同一个 IIFE。App 侧注入前会先看这个标记：
   * 插件已经把它设为 true → App 侧跳过，避免监听器注册两次、CSS 双份。
   * 标记必须在幂等守卫**之前**设：插件路径走到这里就说明代码已就位。
   */
  W.__dshMobileUiActive = true;
  // 幂等守卫。迭代调试时可以先设 window.__dshMobileForce = true 再注入本文件，
  // 否则会调用上一次注入留下的旧闭包（旧 CSS / 旧逻辑），改了却看不到效果。
  if (W.__dshMobilePatch && !W.__dshMobileForce) { W.__dshMobilePatch(); return; }

  /*
   * 窄屏阈值（2026-10-21 从 700 提到 900，修平板"一开侧边栏聊天就被挤成一条"）。
   *
   * 判据不是"这是手机还是平板"，而是**放下侧边栏之后聊天还剩多少**：
   * DSH 的侧边栏在桌面布局里是 360px 的常驻列，平板竖屏（常见 800~834 CSS px）
   * 减掉 360 只剩 440，再加上消息区的内边距就窄得没法读 ——
   * 用户拍的就是这个：一拉侧边栏，对话被压成一窄条。
   *
   * 360（侧边栏）+ 540（聊天最低可读宽度）≈ 900。
   * 小于它的设备（手机、竖屏平板、横屏小屏）统一走"抽屉浮层"：
   * 侧边栏变成 280px 的覆盖层盖在对话上，聊天永远满宽。
   * 大于它的（横屏平板、大屏）才保留 DSH 自己的常驻双栏。
   */
  var NARROW_PX = 900;
  /*
   * 更稳的"这是不是窄屏"判据（2026-11-25，修设置页偶发横版）。
   *
   * 只看 window.innerWidth 不可靠：WebView 的 viewport 异常（默认 980、桌面模式）、
   * 显示大小被调小、折叠屏切换时，innerWidth 会大于真实屏宽，于是补丁判成"宽屏"、
   * 设置页就退回桌面左右两栏。这里取四个来源的**最小值**，再用"触屏 + 物理短边<600"兜底。
   * 平板（短边>=600）与横屏大屏的判定与以前完全一致。
   */
  function narrowNow() {
    var ws = [], v;
    try { v = window.innerWidth; if (v > 0) ws.push(v); } catch (e0) { }
    try { v = screen && screen.width; if (v > 0) ws.push(v); } catch (e1) { }
    try { v = document.documentElement.clientWidth; if (v > 0) ws.push(v); } catch (e2) { }
    try { v = window.visualViewport && window.visualViewport.width; if (v > 0) ws.push(v); } catch (e3) { }
    var w = ws.length ? Math.min.apply(null, ws) : (window.innerWidth || 0);
    if (w < NARROW_PX) return true;
    try {
      if (window.matchMedia && window.matchMedia('(pointer:coarse)').matches) {
        var sw = screen.width, sh = screen.height;
        if (sw > 0 && sh > 0 && Math.min(sw, sh) < 600) return true;
      }
    } catch (e4) { }
    return false;
  }
  /** head 里必须有 width=device-width,initial-scale=1,viewport-fit=cover：没有就补，有但不对就纠正。 */
  function ensureViewport() {
    try {
      var head = document.head || document.getElementsByTagName('head')[0];
      if (!head) return;
      var want = 'width=device-width,initial-scale=1,viewport-fit=cover';
      var metas = document.querySelectorAll('meta[name="viewport"]');
      if (!metas.length) {
        var m = document.createElement('meta');
        m.setAttribute('name', 'viewport');
        m.setAttribute('content', want);
        head.appendChild(m);
        return;
      }
      for (var i = 0; i < metas.length; i++) {
        var c = (metas[i].getAttribute('content') || '').replace(/\s+/g, '').toLowerCase();
        var okW = /(^|,)width=device-width(,|$)/.test(c);
        var okS = /(^|,)initial-scale=1(\.0)?(,|$)/.test(c);
        var okV = /(^|,)viewport-fit=cover(,|$)/.test(c);
        if (!(okW && okS && okV)) metas[i].setAttribute('content', want);
      }
    } catch (e) { }
  }
  /*
   * 顶部布局与轮询的统一参数。
   *
   * 之前这三个数字散在三处硬写（6 / 800 / 15），改一处就把另一处碰歪 ——
   * 下面的鲸鱼、侧边栏、主界面三个定位都只读这里。
   */
  var TOP_GAP     = 6;          // 顶部留白：状态栏高度减去它
  var POLL_MS     = 2000;       // 主题 / 位置校准间隔（原 800ms，2026-10 发热优化）
  var RAIL_NUDGE  = 0;          // 悬浮鲸鱼相对内容基准的微调（当前为 0）

  /*
   * 定时器回收 + 低电量降频（2026-11-27 适配低电量模式）。
   * 以前 setInterval 只挂不清，WebView 重载一次就多一套计时器，越用越费电。
   * 低电量模式下按 lowMul（默认 3 倍）跳过多余轮询周期，避免降频 CPU 被轮询打满。
   */
  var lowPower = false;
  function detectInitialLowPower() {
    try {
      if (W.DshAndroid && W.DshAndroid.isPowerSaveMode) return !!W.DshAndroid.isPowerSaveMode();
    } catch (e) { }
    try {
      if (W.matchMedia && W.matchMedia('(prefers-reduced-motion:reduce)').matches) return true;
    } catch (e2) { }
    return false;
  }
  function setLowPower(on) {
    lowPower = !!on;
    try {
      var r = document.documentElement;
      if (!r) return;
      if (lowPower) {
        if (r.getAttribute('data-dsh-low-power') !== '1') r.setAttribute('data-dsh-low-power', '1');
      } else if (r.hasAttribute('data-dsh-low-power')) {
        r.removeAttribute('data-dsh-low-power');
      }
    } catch (e) { }
  }
  W.__dshSetLowPower = setLowPower;
  setLowPower(detectInitialLowPower());

  var timers = [];
  function every(fn, ms, lowMul) {
    var mul = lowMul > 1 ? lowMul : 3;
    var step = 0;
    var h = setInterval(function () {
      if (lowPower) {
        step = (step + 1) % mul;
        if (step !== 0) return;
      }
      fn();
    }, ms);
    timers.push(h);
    return h;
  }
  /*
   * 页面不在前台时**不做**这些周期性校准（2026-10 发热优化）。
   * 用户切到别的 App / 息屏后，WebView 仍会按计时器醒来跑 JS —— 白花 CPU 和电，
   * 而校准结果根本没人看见。回来时各处的 focus/visibility 回调都会再对一次。
   */
  function guarded(fn) {
    return function () { try { if (document.hidden) return; } catch (e) { } return fn(); };
  }
  W.addEventListener('pagehide', function () {
    for (var i = 0; i < timers.length; i++) clearInterval(timers[i]);
    timers.length = 0;
  });
  /*
   * ⚠️ 页面加载失败时，Chromium 显示的是自己的内置错误页
   * （chrome-error://chromewebdata/），那个文档里 **documentElement 是 null**。
   * 我们在 onPageFinished 里是无条件注入的，所以这里必须先退出：
   * 否则下面 `root.setAttribute(...)` 立刻抛异常，整段补丁只跑了一半。
   * （错误页上没有任何 DSH 结构，补丁本来就无事可做。）
   *
   * 放在**最前面**是有意的：一旦发现不是正常文档，就整段不执行 ——
   * 不留半个状态（observer 装了、手表没装之类的）。
   */
  if (!document.documentElement) return;
  var root = document.documentElement;
  var wasOpen = false;          // 设置弹窗上一次是否处于打开状态

  var CSS = [
    /*
     * ══════════ 点击手感（2026-10-21 用户报"点按钮动画卡顿"）══════════
     *
     * 两行都是"去掉浏览器自带的坏东西"，不改变任何布局：
     *
     * ① `-webkit-tap-highlight-color:transparent`
     *    Android WebView 默认会给每个可点元素叠一层**半透明灰块**，按下去先闪一下灰，
     *    再叠上 DSH 自己的按压动画 —— 两套反馈打架，看起来就是"卡一下"。
     *    这个值**必须加 !important**：DSH 前端自己也设了它，不加就压不住。
     *
     * ② `touch-action:manipulation`
     *    关掉"双击缩放"。不关的话 WebView 每次点击都要**先等 300ms** 看是不是双击，
     *    所有按钮的反馈都被推迟 0.3 秒 —— 这就是"点下去半天才有反应"的来源。
     *    manipulation 仍然允许单指滑动和双指缩放，只是不再等双击。
     */
    'html{-webkit-tap-highlight-color:transparent!important;overflow-x:clip!important;}',
    'body,#root,[data-dsh-frame]{overflow-x:clip!important;}',
    'html,body,a,button,[role="button"],[role="treeitem"],input,textarea,'
        + '[contenteditable="true"]{touch-action:manipulation!important;}',
    /*
     * ══════════ 手机端输入框字号跟随 DSH 正文设置（2026-12-11 修复发送瞬间字体跳大 & 不随字号设置变化）══════════
     * 此前硬编码 15px !important 导致输入框不随 DSH 字体大小设置走，且发送清空瞬间占位节点与输入区字号切换闪烁。
     * 现在统一继承 DSH 的 --dsh-content-font-size（默认 14px），与正文完全协调且无跳变。
     */
    'html[data-dsh-mobile="1"] [contenteditable="true"],'
        + 'html[data-dsh-mobile="1"] [contenteditable="true"] p,'
        + 'html[data-dsh-mobile="1"] [contenteditable="true"] ~ [class*="placeholder" i],'
        + 'html[data-dsh-mobile="1"] [data-dsh-composer-ph="1"]{',
    '  font-size:var(--dsh-content-font-size,14px)!important;'
        + 'line-height:calc(22px + var(--dsh-content-font-delta,0px))!important;',
    '}',
    /*
     * ══════════ 真全屏边到边壁纸适配 + 顶栏/边框紧凑对齐 + 扩大对话显示区（2026-12-11）══════════
     * 1) 只在最外层 header 加一次 --dsh-top-pad（修复此前 header 与 titleRow 重复加两次导致标题被压低、与鲸鱼错位）；
     * 2) 标题行固定 42px 居中排布，配合 36px 圆形鲸鱼按钮动态中心齐平，整块顶栏与底边框紧凑协调；
     * 3) 收窄聊天区左右留白与底部输入座外边距，让对话正文上下左右显示空间明显更大。
     */
    'html[data-dsh-e2e="1"] [data-dsh-frame] header[class*="header"],'
        + 'html[data-dsh-e2e="1"] [data-slot="main"] > div > header{',
    '  padding-top:var(--dsh-top-pad,0px)!important;padding-bottom:0!important;'
        + 'height:auto!important;min-height:0!important;box-sizing:border-box!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-dsh-frame] header[class*="header"] [class*="titleRow"],'
        + 'html[data-dsh-mobile="1"] [data-slot="main"] header [class*="titleRow"]{',
    '  padding-top:2px!important;padding-bottom:2px!important;'
        + 'height:42px!important;min-height:42px!important;'
        + 'display:flex!important;align-items:center!important;box-sizing:border-box!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-dsh-frame] header[class*="header"] [role="tablist"],'
        + 'html[data-dsh-mobile="1"] [data-slot="main"] header [role="tablist"]{',
    '  height:32px!important;min-height:32px!important;padding-top:0!important;padding-bottom:0!important;'
        + 'align-items:center!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-dsh-frame] header[class*="header"] [role="tab"],'
        + 'html[data-dsh-mobile="1"] [data-slot="main"] header [role="tab"]{',
    '  padding-top:4px!important;padding-bottom:6px!important;line-height:20px!important;',
    '}',
    /* 扩大对话显示区域：收紧左右页边距、拉宽消息列、精简底部输入框上下外留白 */
    'html[data-dsh-mobile="1"]{',
    '  --dsh-chat-content-width:calc(100vw - 24px)!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-conversation-scroll]{',
    '  padding-left:12px!important;padding-right:12px!important;box-sizing:border-box!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-composer-seat]{',
    '  padding-left:10px!important;padding-right:10px!important;'
        + 'padding-top:4px!important;padding-bottom:6px!important;',
    '}',
    'html[data-dsh-e2e="1"][data-dsh-mobile="1"] [data-slot="sidebar"] > [role="dialog"],'
        + 'html[data-dsh-e2e="1"][data-dsh-mobile="1"] [data-sidebar-right-panel]{',
    '  padding-top:var(--dsh-top-pad,0px)!important;box-sizing:border-box!important;',
    '}',
    /* DSH 0.3.0 全局整页（连接器 / 插件市场 / 定时任务 / Agent 预设等）带 data-global-panel：
       统一让出状态栏与顶部鲸鱼/返回胶囊行，不压住页面标题。 */
    'html[data-dsh-e2e="1"][data-dsh-mobile="1"] [data-dsh-frame] [data-global-panel]{',
    '  padding-top:calc(var(--dsh-top-pad,0px) + 52px)!important;box-sizing:border-box!important;',
    '}',
    /* DSH 0.3.0 悬浮会话面板（SessionPanel）与右侧栏窄屏防溢出 */
    'html[data-dsh-mobile="1"] [data-session-panel="overlay"]{',
    '  max-width:calc(100vw - 16px)!important;z-index:65!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-sidebar-right-panel]{',
    '  max-width:100vw!important;',
    '}',
    'html[data-dsh-e2e="1"][data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"],'
        + 'html[data-dsh-e2e="1"][data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]{',
    '  top:0!important;height:100%!important;max-height:100%!important;'
        + 'padding-top:var(--dsh-top-pad,0px)!important;box-sizing:border-box!important;',
    '}',
    /* 底部统计浮层（「会话统计 / Token 用量」）钉在输入框上方，不随流式输出向上漂移 */
    'html[data-dsh-mobile="1"] [data-dsh-stat-pop="1"]{',
    '  position:fixed!important;top:auto!important;'
        + 'bottom:calc(var(--dsh-composer-height,124px) + 12px)!important;'
        + 'left:12px!important;right:auto!important;max-width:calc(100vw - 24px)!important;'
        + 'transform:none!important;z-index:1060!important;',
    '}',
    /*
     * ══════════ 低电量模式降载（2026-11-27）══════════
     * 系统开启省电模式后 CPU 降频且刷新率锁 60Hz，长过渡动画、毛玻璃滤镜与大面积阴影
     * 会让软件/低频 GPU 合成持续掉帧。这里统一收短过渡与关闭阴影/滤镜，保流畅优先。
     */
    'html[data-dsh-low-power="1"],html[data-dsh-low-power="1"] *{',
    '  scroll-behavior:auto!important;',
    '  backdrop-filter:none!important;-webkit-backdrop-filter:none!important;',
    '}',
    'html[data-dsh-low-power="1"] *,html[data-dsh-low-power="1"] *::before,html[data-dsh-low-power="1"] *::after{',
    '  transition-duration:.01ms!important;transition-delay:0ms!important;',
    '  animation-duration:.01ms!important;animation-iteration-count:1!important;',
    '}',
    'html[data-dsh-low-power="1"] #dsh-rail-btn,'
        + 'html[data-dsh-low-power="1"] [class*="sidebarCol"],'
        + 'html[data-dsh-low-power="1"] [data-slot="sidebar"] [role="dialog"],'
        + 'html[data-dsh-low-power="1"] [data-sidebar-right-panel]{',
    '  box-shadow:none!important;',
    '}',
    /*
     * ⚠️ 必须用 :has(> nav) 把"设置弹窗"和其它弹窗区分开。
     *
     * 之前的写法是裸的 [role="dialog"]，结果把**所有**浮层都改成了
     * display:flex + flex-direction:row —— 典型受害者是「本轮用量」那个
     * token 统计小浮层（它也是 role=dialog，但没有 nav）：
     * 于是它的「标题 / 分隔线 / 明细」被排成横向三列，
     * 每列只有 97~116px 宽、却有 400 多像素高，
     * 中文被挤成竖条贴在右边 —— 就是用户说的"字体会挤在右边"。
     * 实测修前 标题[4,3,116,412] 分隔线[120,3,116,410] 明细[235,3,97,420]，
     * 修后 恢复成纵向堆叠、宽 275。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav){',
    '  width:100vw!important;max-width:100vw!important;',
    '  height:100dvh!important;max-height:100dvh!important;',
    '  padding-top:var(--dsh-top-pad,0px)!important;box-sizing:border-box!important;',
    '  border-radius:0!important;margin:0!important;',
    '  display:flex!important;flex-direction:row!important;',
    '}',
    /* 左栏：列表态占满整宽 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>nav{',
    '  width:100%!important;flex:1 1 auto!important;min-width:0!important;',
    '}',
    /* 右栏：详情态占满整宽 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>div{',
    '  width:100%!important;flex:1 1 auto!important;min-width:0!important;',
    '}',
    /*
     * 列表态：藏右栏。
     *
     * ⚠️ 这里必须写成 **"不是详情态就藏"**，而不是 "是列表态才藏"。
     *
     * 原因：弹窗刚渲染出来的那一瞬间，JS 还没来得及打上 data-dsh-view
     * （apply() 走的是 150ms 去抖）。如果条件是 `[data-dsh-view="list"]`，
     * 那一刻两个条件都不成立 → **左右两栏同时可见**，
     * 用户就会看到"打开设置时先闪一下「通用设置」详情页"。
     * 逐帧实测：t=675ms 弹窗出现、view=null、右栏可见；
     * 直到 t=831ms JS 补上 view=list 才藏起来 —— 中间闪了 156ms。
     *
     * 反过来写之后，弹窗一出现（此时 <html data-dsh-mobile="1"> 早就有了）
     * 右栏就已经是隐藏的，闪不出来。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]):not([data-dsh-view="detail"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>div{display:none!important;}',
    /* 详情态：藏左栏 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"])[data-dsh-view="detail"] [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>nav{display:none!important;}',
    /* 分类按钮拉满宽度，好点；但要排除我们自己注入的返回按钮，
       否则它会被这条规则撑到屏幕外 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>nav button:not([data-dsh-close]){width:100%!important;}',
    'html[data-dsh-mobile="1"] [data-dsh-close]{width:auto!important;flex:0 0 auto!important;}',
    /*
     * 内容区内部：让它真正吃到整屏宽度。
     *
     * 关键坑：这些容器是 content-box，若只给 width:100% 而不改盒模型，
     * padding 会被加在宽度之外（实测 360 + 24×2 = 408px），右侧直接被切掉。
     * 所以必须同时改 box-sizing，并把 max-width 收到 100%（而不是 none）。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>div,',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>div *{',
    '  box-sizing:border-box!important;',
    '  max-width:100%!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>div>div{width:100%!important;}',
    /* 分类列表的标题行：让"设置"和返回按钮分居两侧 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>nav>div:first-child{',
    '  display:flex!important;align-items:center!important;',
    '  justify-content:space-between!important;width:100%!important;',
    '}',
    /* 标题与按钮都不许被压缩，否则「设置」会被挤成一字一行 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"]:not([data-shortcut-modal="sidebar"]):has(>nav)>nav>div:first-child>*{',
    '  flex:0 0 auto!important;white-space:nowrap!important;',
    '}',
    /* 返回按钮 */
    'html[data-dsh-mobile="1"] [data-dsh-back],',
    'html[data-dsh-mobile="1"] [data-dsh-close]{',    '  display:inline-flex;align-items:center;gap:4px;',
    '  margin-right:8px;padding:4px 12px;border-radius:8px;',
    '  border:1px solid rgba(255,255,255,.28);background:transparent;',
    '  color:inherit;font-size:13px;line-height:1.4;cursor:pointer;',
    '}',
    /*
     * ★★★ 老 WebView 兜底（2026-10-27，用户发来 iQOO Neo3 的截图）：
     *     设置弹窗里左栏照常、右栏被挤成一条竖线，中文一字一行
     *     （"设置权限 / 完全权限 / 语言 / 外观"全竖着排）。
     *
     * 根因：上面那 14 条规则全靠 `:has(> nav)` 选中"设置弹窗"，
     * 而 `:has()` 要 Chrome 105+。那台机器的 WebView 更老 →
     * **整套设置弹窗样式静默失效**（没有报错、也没有降级），
     * 弹窗退回 DSH 原生两栏布局：360dp 屏上右栏只剩一百来 dp，
     * DSH 自己的设置行是「标签 + 控件」两端对齐，控件不换行 →
     * 标签被压到最小内容宽度（中文最小就是一列一个字）。
     *
     * 判据（截图里能直接看到的两个铁证）：
     *   · 标题行「设置 返回」紧挨在一起 —— 我们的 space-between 没生效；
     *   · 左栏分类行是 DSH 原生样式，不是我们拉满的整宽按钮。
     *
     * 兜底做法：加一套**属性选择器**版本，属性由 JS 打（见 tagSettingsDialogs()），
     * 任何版本的 WebView 都认。上面那套保留不动 —— 新机器上它更早生效（纯 CSS，
     * 不用等 JS），老的靠这一套。
     *
     * ⚠️ 高度也补了 `100vh`：`dvh` 要 Chrome 108+，老机器上会整条被丢掉。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]{',
    '  width:100vw!important;max-width:100vw!important;',
    '  height:100vh!important;max-height:100vh!important;',
    '  padding-top:var(--dsh-top-pad,0px)!important;box-sizing:border-box!important;',
    '  border-radius:0!important;margin:0!important;',
    '  display:flex!important;flex-direction:row!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>nav{',
    '  width:100%!important;flex:1 1 auto!important;min-width:0!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>div{',
    '  width:100%!important;flex:1 1 auto!important;min-width:0!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]):not([data-dsh-view="detail"]) [role="dialog"][data-dsh-settings]>div{display:none!important;}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"])[data-dsh-view="detail"] [role="dialog"][data-dsh-settings]>nav{display:none!important;}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>nav button:not([data-dsh-close]){width:100%!important;}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>div,',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>div *{',
    '  box-sizing:border-box!important;max-width:100%!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>div>div{width:100%!important;}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>nav>div:first-child{',
    '  display:flex!important;align-items:center!important;',
    '  justify-content:space-between!important;width:100%!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [role="dialog"][data-dsh-settings]>nav>div:first-child>*{',
    '  flex:0 0 auto!important;white-space:nowrap!important;',
    '}',
    /*
     * 提问卡片（ask_user_question）的底部按钮行：
     * 实测 footer 宽 230（内容 210），而 footerActions 宽 153，
     * 两者相加超出 → 「提交」按钮右边界跑到 366 > 视口 360，被切掉。
     * 解法：让 footer 允许换行，并让按钮组右对齐。
     */
    'html[data-dsh-mobile="1"] [data-dsh-qfooter]{',
    '  flex-wrap:wrap!important;row-gap:8px!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-dsh-qactions]{',
    '  flex-wrap:wrap!important;margin-left:auto!important;',
    '  justify-content:flex-end!important;max-width:100%!important;',
    '}',
    'html[data-dsh-mobile="1"] [data-dsh-qactions]>*{flex:0 0 auto!important;}',
    /* 卡片两侧留白收窄，让内容更宽 */
    'html[data-dsh-mobile="1"] [data-dsh-qframe]{',
    '  padding-left:10px!important;padding-right:10px!important;',
    '}',
    /*
     * 左上角浮动鲸鱼按钮：侧边栏收起后用它唤出。
     * 只在收起状态显示（展开后 DSH 自己的侧边栏里就有切换按钮）。
     */
    /*
     * 左上角浮动鲸鱼按钮 —— 2026-10-17 重做外观 + 修位置。
     *
     * 改动前：42×42 深灰圆片、白色鲸鱼、右下还压着一个小方块图标；
     *         top 算成「8 + 状态栏高度」，比标题行低一整行，盖住「对话 / 轨迹」标签。
     * 改动后：40×40 浅色圆角方块（squircle）、蓝色鲸鱼、去掉内层小图标；
     *         top 直接取状态栏高度，与标题行齐平。
     */
    '#dsh-rail-btn{',
    /*
     * top 运行时由 syncRailPin() 与标题行垂直中心实时对齐；36×36 精巧圆钮，与 42px 标题行中心完美平齐。
     */
    '  position:fixed;left:10px;top:6px;width:36px;height:36px;',
    '  border:none;border-radius:50%;z-index:950;',
    '  background:rgba(255,255,255,.94);color:#3b6ef5;cursor:pointer;',
    '  display:flex;align-items:center;justify-content:center;',
    '  box-shadow:0 1px 4px rgba(0,0,0,.14);',
    '  transition:opacity .2s ease,transform .22s cubic-bezier(.33,1,.68,1);',
    '  opacity:1;transform:scale(1);',
    '}',
    '#dsh-rail-btn svg{width:20px;height:20px;}',
    /* 按下反馈：原来点下去没任何变化，发虚。只缩 6%，不影响位置。 */
    '#dsh-rail-btn:active{transform:scale(.94);}',
    /* 整页视图（Agent 预设 / 插件 / 自动化等）顶部胶囊返回键，与左上角鲸鱼中心齐平，不遮挡标题 */
    '#dsh-page-back-btn{',
    '  position:fixed;left:54px;top:8px;height:32px;padding:0 12px;',
    '  border:1px solid rgba(0,0,0,.10);border-radius:999px;z-index:1200;',
    '  background:rgba(255,255,255,.94);color:#1f2937;cursor:pointer;',
    '  display:none;align-items:center;justify-content:center;gap:4px;',
    '  font-size:13px;font-weight:500;line-height:1;white-space:nowrap;',
    '  box-shadow:0 1px 4px rgba(0,0,0,.12);',
    '  transition:opacity .16s ease,transform .16s ease;',
    '}',
    '#dsh-page-back-btn:active{transform:scale(.95);}',
    'html[data-dsh-mobile="1"] body[data-dsh-fullpage="1"] #dsh-page-back-btn{display:inline-flex!important;}',
    'html[data-dsh-mobile="1"] body:has([data-dsh-frame]:not([data-sidebar-collapsed])) #dsh-page-back-btn,'
        + 'html[data-dsh-mobile="1"] body:has([role="dialog"]:not([data-shortcut-modal="sidebar"])) #dsh-page-back-btn{display:none!important;}',
    'html[data-dsh-mobile="1"] body[data-dsh-drawer-open="1"] #dsh-page-back-btn,'
        + 'html[data-dsh-mobile="1"] body[data-dsh-dialog-open="1"] #dsh-page-back-btn{display:none!important;}',
    /*
     * ⚠️ 不要用 `#dsh-rail-btn > :not(svg)` 去清内层 ——
     * 实测鲸鱼本身就是个非 svg 的子节点，那条规则会把鲸鱼一起隐藏，
     * 只剩 DSH 自带的侧边栏图标（2026-10-17 踩到，已撤）。
     */
    /* 用淡出+缩小代替 display 切换，才有过渡动画 */
    /*
     * ⚠️ 0.2.2 上这条**不能生效**（2026-11-05 用户报「按按钮按不出抽屉」）。
     * 新内核的抽屉状态是它自己的 data-sidebar-collapsed，我们的 data-dsh-rail-hidden
     * 只是个残留标记；一旦它被清掉（切到宽屏再切回来就会），鲸鱼就淡出成
     * opacity:0 + pointer-events:none —— 用户看得见按钮位置却点不动任何东西。
     * 所以只在老内核上保留这条淡出。
     */
    'html:not([data-dsh-v22="1"]) body:not([data-dsh-rail-hidden="1"]) #dsh-rail-btn{',
    '  opacity:0;transform:scale(.8);pointer-events:none;',
    '}',
    /* 侧边栏隐藏时，DSH 自带的「打开侧边栏」按钮会飘到右上角（重复且碍眼），
       由浮动鲸鱼按钮替代它。用 :not(#dsh-rail-btn) 避免误伤自己。 */
    /*
     * DSH 自带的左侧边栏开关**一律**隐藏 —— 由浮动鲸鱼按钮替代。
     *
     * 原来只在"收起态"隐藏，于是展开/收起的中间态它会闪出来
     * （用户看到的就是"新对话页右上角莫名多出一个「打开侧边栏」"）。
     * 这个按钮任何时刻都不需要，就无条件隐藏。
     * 注意用**精确匹配**（=）而不是 *=，否则会把抽屉里的「收起侧边栏」也误杀。
     */
    'button[aria-label="打开侧边栏"],',
    'button[aria-label="显示侧边栏"]:not(#dsh-rail-btn),',
    'html[data-dsh-mobile="1"] [data-shell-leading] button[data-sidebar-opener]{',
    '  display:none!important;',
    '}',
    /*
     * 右侧边栏的开关：**保留**（用户要求在任务页能打开工作区文件面板）。
     *
     * 早先我误判它"没什么用"就删掉了 —— 那是错的。实测 DSH 的右侧栏是一个
     * **自带过渡的文件面板**：`P3OORG_panel`，`transition: transform .3s
     * cubic-bezier(.4,0,.2,1)`，收起时 `translateX(360px)`、展开时 `none`，
     * 里面列的是当前工作区的文件（AGENTS.md / hello.txt / …），真的能用。
     * 当时看着"点了没反应"，其实是被侧边栏那个 2147482000 的 z-index 盖住了，
     * 跟这个按钮本身无关。
     *
     * 只在**非落地页**显示：还没选工作区时它打开也是空的。
     */
    'body[data-dsh-landing="1"] button[aria-label="打开右侧边栏"],',
    'body[data-dsh-landing="1"] button[aria-label="显示右侧边栏"]{',
    '  display:none!important;',
    '}',
    /*
     * 栅格必须**恒定**：侧边栏永不占栅格，主内容永远满宽满高。
     *
     * 为什么：DSH 展开态用的是单列栅格（grid-template-columns:360px），
     * 于是 sidebarCol 占第 1 行，centerCol / rightbarCol 被挤到第 2、3 行，
     * 而且高度被压成 **0**。我们收起时设的却是三列 0px 1fr 0px。
     * 两者**轨道数不同**，grid-template-columns 根本无法插值 ——
     * 这就是"切换时先蹦出别的页面、完全不平滑"的根因。
     * 现在两个状态共用同一套三列栅格，抽屉只靠 transform 平移。
     */
    'html[data-dsh-mobile="1"] [data-dsh-frame]{',
    '  grid-template-columns:0px 1fr 0px!important;',
    '}',
    /* 显式钉住各列与行：抽屉改成 fixed 之后，自动流也不会把主内容挤进 0 宽的列。
       行也钉在第 1 行 —— DSH 展开态会把 centerCol 排到第 2 行并压成 0 高，
       钉住之后它永远在主行、永远满高。（不覆盖 grid-template-rows，
       保留 DSH 自己的行定义，只靠 grid-row 定位，改动面更小。） */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22="1"]) [data-dsh-frame]>[class*="sidebarCol"]{grid-column:1!important;grid-row:1!important;}',
    'html[data-dsh-mobile="1"] [data-dsh-frame]>[class*="centerCol"]{grid-column:2!important;grid-row:1!important;}',
    'html[data-dsh-mobile="1"] [data-dsh-frame]>[class*="rightbarCol"]{grid-column:3!important;grid-row:1!important;}',
    /*
     * 侧边栏改成**覆盖式抽屉**，用 transform 平移。
     *
     * 之前是对 width 做过渡：内容宽度不变、只是被 overflow 裁掉，
     * 视觉上就是"一个页面被横向压扁、同时露出下面的另一个页面"。
     * transform 是合成层动画，既平滑又完全不触碰布局。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22="1"]) [class*="sidebarCol"]{',
    '  position:fixed!important;left:0;top:0;bottom:0;',
    '  width:280px!important;max-width:82vw!important;min-width:0!important;',
    /*
     * ⚠️ z-index 必须**低于** DSH 自己那些 portal 到 body 的浮层，否则会把它们盖住。
     * 实测 DSH 的取值：气泡提示 100、工作区选择弹窗 1000、视图选项菜单 1100。
     * 之前这里写的是 2147482000，结果点「视图选项」菜单其实**已经打开了**
     * （DOM 里 position:fixed、z-index:1100、坐标也对），
     * 却被侧边栏整个盖在下面 —— 用户看到的就是"点了没反应"。
     * 取 900：高于 frame 内的 overlayLayer(20) / handle(11)，低于上面三个。
     */
    '  z-index:900!important;',
    '  overflow:hidden!important;',
    '  box-shadow:0 0 24px rgba(0,0,0,.5);',
    '  transition:transform .26s cubic-bezier(.33,1,.68,1)!important;',
    '}',
    /*
     * ⚠️ 展开态必须显式写 transform:none，并且**不能**用 will-change:transform。
     *
     * 原因：transform（以及 will-change:transform）会为 position:fixed 的后代
     * **创建包含块**。DSH 的设置弹窗就是渲染在侧边栏子树里的，
     * 于是它不再相对视口定位，而是被按抽屉的宽度裁切 ——
     * 实测弹窗只有 280px 宽（正好等于抽屉宽度），
     * 而它本该铺满整屏（my CSS 里写的是 width:100vw）。
     * 像素扫描证据：弹窗底色 44,44,46 只覆盖 x=0..839（1080 宽屏，
     * 即 280 CSS px），x≥882 是后面的聊天界面。
     * 副作用：从侧边栏进去的设置页、以及里面注入的「API Key / 手机控制」
     * 两个入口全都被挤成一条窄栏。
     */
    /*
     * ⚠️ 这两条**必须**限定在手机模式（data-dsh-mobile="1"）里（2026-10-21 修平板死锁）。
     *
     * 它们在平板上的后果是灾难性的：平板走的是 DSH 自己的常驻双栏，
     * 侧边栏是**栅格里的一个 360px 列**。一旦我们写了 data-dsh-rail-hidden=1，
     * 这条 transform 会把侧边栏平移到屏幕外 —— 但**栅格列还占着那 360px**，
     * 于是聊天区继续被挤在右边一条窄缝里，而侧边栏**看不见也点不到**；
     * 平板路径下鲸鱼按钮的点击是被忽略的，用户没有任何办法恢复。
     *
     * 触发它的路径还特别日常：平板的内联侧边栏里点一下某个会话，
     * patchDrawerAutoClose 就会调 requestRail(true)（它原来是给手机写的）。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22="1"]) body:not([data-dsh-rail-hidden="1"]) [class*="sidebarCol"]{',
    '  transform:none!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22="1"]) body[data-dsh-rail-hidden="1"] [class*="sidebarCol"]{',
    '  transform:translateX(-100%)!important;box-shadow:none;',
    '}',
    /*
     * 关掉 DSH 0.2.2 自带的「手机/平板布局」，交互仍旧走本补丁（2026-11-05）。
     *
     * 0.2.2 起，视口窄于 768px 时 DSH 自己会切到官方窄屏模式：
     * 给 frame 打 data-sidebar-drawer / data-sidebar-collapsed，
     * 盖一层 drawerMask 遮罩，并用它自己的 narrowExpanded 状态接管侧栏收起/展开。
     * 用户觉得那套不顺手，要求保留现在这一套 —— 所以只留官方的 DOM，
     * 视觉与状态全部交回本补丁。
     *
     * 实测（真机 0.2.2-rc.1）：frame 上同时挂着 data-sidebar-drawer 和
     * data-sidebar-collapsed，官方 CSS 用 visibility:hidden 把侧栏藏死；
     * 本补丁是靠 transform 平移，两边状态一旦错开就会出现
     * 「点了鲸鱼、侧栏还是不出现」—— 所以强制可见，位移仍由本补丁控制。
     */
    /*
     * 遮罩（2026-11-05 改）：它不只是"变暗那一层"，还是**点空白处收起抽屉的点击捕手**。
     * 之前为了不挡视线写成 display:none，结果用户点抽屉右边完全没反应。
     * 现在：留着它、但把颜色和模糊都抹掉 —— 视觉上不存在，点击照样能收抽屉。
     */
    'html[data-dsh-mobile="1"] [class*="drawerMask"]{',
    '  background:none!important;backdrop-filter:none!important;-webkit-backdrop-filter:none!important;',
    '}',
    'html[data-dsh-mobile="1"]:not([data-dsh-v22="1"]) [data-sidebar-drawer] [class*="sidebarCol"]{',
    '  visibility:visible!important;opacity:1!important;',
    '}',
    /*
     * 鲸鱼按钮的落点（0.2.2 真机上它被顶部栏整个盖住）。
     *
     * 原落点是 left:8 / top:8，那是按 rc.3 的顶栏高度调的；
     * 0.2.2 顶部栏更高（标题 + 视图 tab 两行）且 z-index 压在上面，
     * 于是按钮既看不见也点不到 —— 用户报的「鲸鱼没了、会话打不开」就是它。
     */
    'html[data-dsh-mobile="1"] #dsh-rail-btn{',
    '  z-index:1200!important;left:10px!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] #dsh-rail-btn{',
    '  top:56px!important;',
    '}',
    /*
     * 隐藏 DSH 的浮动提示气泡（Tooltip 组件的 .bubble）。
     *
     * 两个独立的毛病都出在它身上：
     *  1) **点一下就不消失。** 桌面端它靠 mouseleave 关掉，触屏没有 hover，
     *      实测点「复制」后它出现（SPAN._bubble_1nw3t_1，position:fixed、
     *      z-index:100），然后**永久停在屏幕上**，正好压在附件卡片上。
     *  2) **位置还会跑偏。** 它是 position:fixed，而侧边栏上有 transform，
     *      transform 会给 fixed 后代创建新的包含块 ——
     *      于是本该在左上角的气泡跑到右上角（用户截图里那个"打开侧边栏"）。
     *
     * ⚠️ 2026-11-07 线上事故：这条规则原本写的是 `[class*="_bubble_"]`，
     * 把**用户自己发的消息气泡**也一起藏了 —— 0.2.2 的用户消息用的是
     * `dsh-client-ui-primitives` 里的 `UserMessageBubble.module.css`，
     * 类名同样带 `_bubble_`（真机实测 `_bubble_1sgyj_1`）。症状就是
     * 「用户发的消息完全不渲染、助手回复正常」（Xiaomi 24122RKC7C 报告）。
     *
     * 现在按 Tooltip 组件的**结构属性**定位：它的 .bubble 一定带 data-side
     * （left/right/top/bottom，用来决定浮出方向），用户消息气泡没有这个属性。
     * 不依赖哈希（哈希每个版本都变），也不依赖 role（有的实例不带 role）。
     */
    '[class*="_bubble_"][data-side]{display:none!important;}',
    'html[data-dsh-mobile="1"] [role="tooltip"]{display:none!important;}',
    /*
     * 对话标题避让浮动鲸鱼：
     * 实测会话标题按钮在 [20,11]，鲸鱼占 [8..50]，两者重叠。
     * 侧边栏隐藏时把标题行整体右移，腾出鲸鱼的位置。
     */
    'html[data-dsh-mobile="1"] body[data-dsh-rail-hidden="1"] [class*="titleRow"],'
        + 'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [class*="titleRow"]{',
    '  padding-left:52px!important;',
    '}',
    /*
     * 非手机模式（真平板）下**不要**显示浮动鲸鱼。
     *
     * 平板的侧边栏是常驻的，鲸鱼按钮既不该出现，点了也不会有效果
     * （railTapHandler 在宽屏早早 return）。留着就是一个挡视线、点了没反应的死按钮。
     */
    'html:not([data-dsh-mobile="1"]) #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /*
     * （原来的 grid-template-columns / width 过渡已删除 —— 见上面抽屉那段：
     *   轨道数变化无法插值，width 过渡又会把内容横向压扁，
     *   两者正是"切换不流畅、先弹出别的页面"的原因。）
     */
    /* 工作区选择器的快捷入口 */
    '[data-dsh-shortcuts]{',
    '  display:flex!important;flex-wrap:wrap;gap:8px;',
    '  padding:10px 12px 6px 12px;width:100%!important;',
    '  height:auto!important;min-height:0!important;',
    '}',
    '[data-dsh-shortcuts]>button{',
    '  flex:0 0 auto;padding:7px 12px;border-radius:999px;font-size:13px;',
    '  border:1px solid rgba(255,255,255,.22);background:rgba(255,255,255,.06);',
    '  color:inherit;cursor:pointer;white-space:nowrap;',
    '}',
    /* 可下钻的目录选择菜单 */
    '[data-dsh-dirmenu]{padding:8px 12px;width:100%!important;box-sizing:border-box!important;}',
    '.dsh-dm-path{font-size:12px;opacity:.7;margin-bottom:6px;word-break:break-all;}',
    '.dsh-dm-bar{display:flex;gap:8px;margin-bottom:8px;}',
    '.dsh-dm-bar>button{flex:1 1 auto;padding:8px 10px;border-radius:8px;font-size:13px;',
    '  border:1px solid rgba(255,255,255,.22);background:rgba(255,255,255,.06);color:inherit;cursor:pointer;}',
    '.dsh-dm-pick{background:rgba(80,140,255,.3)!important;border-color:rgba(130,175,255,.55)!important;}',
    '.dsh-dm-list{display:flex;flex-wrap:wrap;gap:8px;max-height:42vh;overflow:auto;}',
    '.dsh-dm-list>button{flex:0 0 auto;padding:7px 12px;border-radius:8px;font-size:13px;',
    '  border:1px solid rgba(255,255,255,.18);background:rgba(255,255,255,.04);color:inherit;cursor:pointer;}',
    '.dsh-dm-empty{font-size:12px;opacity:.55;}',
    /*
     * 右侧栏的「图片预览」：把原图缩到能看全。
     *
     * 实测（聊天里文件卡片 →「在侧边栏预览」）：DSH 的预览组件是给**桌面**设计的，
     * 图片按原始尺寸渲染、不做任何缩放：
     *   .JFRUHG_frame { width:max-content; min-width:100%; padding:8px }
     *   .JFRUHG_image { width:auto; max-width:none; max-height:none; margin:auto }
     * 于是 1080×2376 的截图在 360px 宽的面板里仍然是 1080px 宽，
     * 只露出一个角、还能横向拖 —— 用户看到的就是
     * **"点预览弹出来了，但什么都看不见"**。
     * 实测数据：img 盒 1080×2376 且 y=-1177；body scrollWidth=1096 vs clientWidth=352。
     *
     * 手机上正确的行为是"缩到能看全"：宽度撑满面板、但**不放大**小图，
     * 高度按比例，纵向仍然可以滚（长截图要能往下看）。
     * 修后实测：img 336×739、scrollWidth 352 = clientWidth 352，横向不再溢出。
     *
     * 定位用 data-image-preview / data-sidebar-right-panel 两个**稳定属性**，
     * 不依赖 CSS Module 的哈希类名；也**不加** data-dsh-mobile 限定 ——
     * 平板的右侧栏一样窄，同样需要缩。
     */
    '[data-sidebar-right-panel] [data-image-preview]{',
    '  width:100%!important;min-width:0!important;',
    '  height:auto!important;min-height:0!important;',
    '}',
    '[data-sidebar-right-panel] [data-image-preview]>img{',
    '  width:auto!important;max-width:100%!important;',
    '  height:auto!important;max-height:none!important;margin:0 auto!important;',
    '}',
    /*
     * 会话行右侧的「…」**常显**。
     *
     * 桌面端靠 hover 才显示它；手机上点一下行就直接切会话了，
     * 于是"点「…」开菜单"这条路根本走不到（这正是用户反馈的
     * "为了归档得先被迫切走一次"）。
     *
     * 试过"长按出菜单"，不可行：DSH 的 Menu 带 closeOnPointerLeave，
     * 手指一抬菜单就关（详见下面那段说明）。所以最稳的做法是让「…」
     * 一直看得见、点得到 —— 点它开菜单、点行切会话，互不干扰。
     *
     * 0.2.0 的 rowActions 里还多了「归档会话」「置顶会话」两个内联按钮，
     * 三个图标并排太挤，这里只留「…」（归档/置顶在菜单里也有）。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [class*="sidebarCol"] [role="treeitem"]:not([aria-expanded]) [class*="rowActions"]{',
    '  display:inline-flex!important;',
    '}',
    /*
     * ───── 0.2.2 专用覆盖（2026-11-05 真机实测后加的）─────
     *
     * 1) 抽屉顶部透光：0.2.2 给 pI_x6G_sidebarCol 加了 32px 的 padding-top，
     *    于是抽屉从标题栏下面才开始，上面露出一条聊天界面。
     *    手机上没有理由留这条缝 —— 抽屉就该从窗口顶边开始。
     */
    'html[data-dsh-mobile="1"][data-dsh-v22="1"] [class*="sidebarCol"]{',
    '  padding-top:0!important;',
    '}',
    /*
     * 上面那条其实**改不动**：0.2.2 给侧栏列的 padding-top 是内联 + !important，
     * 内联 !important 连 CSS !important 都盖不过，JS 删掉后 React 又会立刻写回。
     * 所以换个打法 —— 不跟它抢 padding，直接把抽屉面板自身往上拉、加高同样数值，
     * 视觉效果等价，而且不受 React 重渲染影响。
     */
    /*
     * 鲸鱼按钮的出现条件（2026-11-05 用户报「进别的界面它也不消失」）：
     *   · 抽屉本身开着 → 它是关按钮的位置，藏掉（点空白/点鲸鱼都能收，藏掉更干净）；
     *   · 任何**非侧栏**的弹窗（设置、插件页、预览…）开着 → 藏掉，别压在人家的标题上。
     */
    /*
     * 鲸鱼按钮挂在 body 上（不是 frame 的子元素），所以判据必须用 :has() 去问 frame。
     * 之前写成 [data-dsh-frame]:not(...) #dsh-rail-btn 根本选不中，用户才会看到
     * 「抽屉打开了鲸鱼还在」。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v21="1"]) body:has([data-dsh-frame]:not([data-sidebar-collapsed])) #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    'html[data-dsh-mobile="1"] body:has([role="dialog"]:not([data-shortcut-modal="sidebar"])) #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /* Chrome < 105 不支持 :has()，上面的规则会被整条丢弃 → 用 tagOverlayState() 打的 body 属性兜底 */
    'html[data-dsh-mobile="1"]:not([data-dsh-v21="1"]) body[data-dsh-drawer-open="1"] #dsh-rail-btn,',
    'html[data-dsh-mobile="1"] body[data-dsh-dialog-open="1"] #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /*
     * 会话行右侧的「…」按钮（2026-11-05 用户报「点右侧直接进了会话，不弹菜单」）：
     * 0.2.2 把它做成了 hover 才出现的 0 宽按钮，触屏没有 hover，于是永远点不到。
     * 手机上让它常显、给足点击宽度。
     */
    'html[data-dsh-mobile="1"] [role="treeitem"] [class*="iconButton"]{',
    '  width:auto!important;min-width:26px!important;opacity:1!important;',
    '  pointer-events:auto!important;visibility:visible!important;display:inline-flex!important;',
    '}',
    /*
     * 设置页（含插件/模型这些子页）铺不透明底色（2026-11-05 用户截图：
     * 聊天壁纸透到插件页上，文字糊在图上没法看）。
     * 用数据页自带的颜色变量，深色/浅色主题都跟着走。
     */
    'html[data-dsh-mobile="1"] [role="dialog"][data-shortcut-modal="settings"],',
    'html[data-dsh-mobile="1"] [role="dialog"][data-dsh-page]{',
    '  background:var(--dsw-alias-bg-base,#0b0e13)!important;',
    '  backdrop-filter:none!important;-webkit-backdrop-filter:none!important;',
    '}',
    /*
     * 设置整页钉死在视口内并显式保底 3 行网格（2026-12-04 修复 Chrome 104 WebView 设置顶栏与分类切换条被顶出屏外）：
     *
     * 实测真机事故（Android 13 / Chrome 104）：
     *   1) 旧规则只写了 height:calc(100dvh - ...)，dvh 要 Chrome 108+，在 Chrome 104 上整条作废；
     *   2) DSH 0.2.2 的 SettingsRoot overlay 是 display:flex; align-items:center，
     *      且窄屏媒体查询编译为 @media (width<=767px)；当面板高度未受视口约束时被内容撑高，
     *      flex 居中把「设置标题 + 关闭× + 横向分类切换条」整整 ~100px 顶出屏幕顶端。
     *
     * 现在改用 position:fixed + top/left/right/bottom + height:calc(100% - var(--dsh-top-pad,0px))，
     * 不依赖 dvh、不依赖 :has()、也不依赖 overlay 的 flex 居中，在 Chrome 80~140 上均与原生窄屏 1:1 对齐。
     */
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"],',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]{',
    '  position:fixed!important;',
    '  top:var(--dsh-top-pad,0px)!important;left:0!important;right:0!important;bottom:0!important;',
    '  width:100%!important;max-width:none!important;',
    '  height:calc(100% - var(--dsh-top-pad,0px))!important;',
    '  max-height:calc(100% - var(--dsh-top-pad,0px))!important;',
    '  margin:0!important;border-radius:0!important;overflow:hidden!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]),',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]){',
    '  display:grid!important;',
    '  grid-template-columns:minmax(0,1fr) auto!important;',
    '  grid-template-rows:auto auto minmax(0,1fr)!important;',
    '  grid-template-areas:"title header" "nav nav" "options options"!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) > [class*="_navTitle"],',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) > [class*="_navTitle"]{',
    '  grid-area:title!important;padding:18px 0 0 16px!important;',
    '  overflow:hidden!important;white-space:nowrap!important;text-overflow:ellipsis!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) > [class*="_header"],',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) > [class*="_header"]{',
    '  grid-area:header!important;height:auto!important;padding:16px 16px 0 10px!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) > nav,',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) > nav{',
    '  grid-area:nav!important;padding:0!important;min-width:0!important;min-height:0!important;',
    '  width:100%!important;max-width:none!important;display:flex!important;flex-direction:column!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) [class*="_navList"],',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) [class*="_navList"]{',
    '  display:flex!important;flex-direction:row!important;gap:4px!important;',
    '  padding:12px 16px 14px!important;width:100%!important;max-width:none!important;',
    '  overflow-x:auto!important;overflow-y:hidden!important;box-sizing:border-box!important;',
    '  scrollbar-width:none!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) [class*="_navList"] button,',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) [class*="_navList"] button{',
    '  flex:1 0 auto!important;min-width:108px!important;justify-content:center!important;padding:0 14px!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-shortcut-modal="settings"]:not([data-td6]) [class*="_options"],',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] [role="dialog"][data-dsh-page]:not([data-td6]) [class*="_options"]{',
    '  grid-area:options!important;min-width:0!important;min-height:0!important;',
    '  width:100%!important;max-width:none!important;padding:0 16px 24px!important;',
    '  overflow-y:auto!important;box-sizing:border-box!important;',
    '}',
    'html[data-dsh-mobile="1"] [role="dialog"][data-shortcut-modal="settings"] > *,',
    'html[data-dsh-mobile="1"] [role="dialog"][data-dsh-page] > *{',
    '  background-color:var(--dsw-alias-bg-base,#0b0e13);',
    '}',
    'html[data-dsh-mobile="1"] [role="treeitem"] [class*="rowActions"]{',
    '  opacity:1!important;pointer-events:auto!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"][data-dsh-sb-gap="1"]:not([data-dsh-e2e="1"]) [data-slot="sidebar"] > [role="dialog"]{',
    '  margin-top:-32px!important;height:calc(100% + 32px)!important;max-height:none!important;',
    '}',
    /*
     * 强制窄屏版式兜底（2026-11-25，2026-12-04 修正选择器空格）：
     * _panel 与 [role="dialog"] 在同一个 DOM 节点上，去掉中间空格。
     */
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"][data-dsh-force-narrow="1"] [role="dialog"][data-dsh-page]:not([data-td6])[class*="_panel"]{',
    '  display:grid!important;',
    '  grid-template-columns:minmax(0,1fr) auto!important;',
    '  grid-template-rows:auto auto minmax(0,1fr)!important;',
    '  width:100%!important;height:100%!important;',
    '  max-width:none!important;max-height:none!important;',
    '  border-radius:0!important;',
    '}',
    /*
     * 2) 设置弹窗在 0.2.2 上**完全交给 DSH 原生**。
     *
     * 这里原本有三条想把「title / header / options 三项横排」掰成竖排的规则，
     * 选择器写成了 `:not([data-dsh-v22="1"])[data-dsh-v22="1"]` —— 自相矛盾、
     * 永远不会命中（一直是死代码）。而 0.2.2 自己就有
     * `@media (width<=767px)` 的窄屏版式（nav 变横向 tab、options 吃满宽），
     * 本机 360×780 实测原生就是对的，硬掰反而会把设置页挤坏。
     * 所以这段直接删掉，别再拿它当"已经修过设置页"的证据。
     *
     * 2026-11-22 用户报的「设置界面无法正常显示」，实测根因在内核不在样式：
     * 0.2.2-rc.1 的设置写盘整条路会抛
     * `dsh: profile reload requires the root Include entry`，
     * 于是点保存没反应、页面停在错误态 —— 换到 rc.5 后同一操作正常落盘
     * （见 KernelUpgrade.BUNDLED_VERSION 的说明）。
     */
    'html[data-dsh-mobile="1"]:not([data-dsh-v22real="1"]) [class*="sidebarCol"] [role="treeitem"]:not([aria-expanded]) [class*="rowActions"] button:not([aria-label*="的操作"]){',
    '  display:none!important;',
    '}',
    /*
     * 右侧栏 / 插件页打开时**藏掉浮动鲸鱼**。
     *
     * 这两个界面都是整屏的，而鲸鱼固定在左上角 (12,12) 34×34 ——
     * 实测正好压住右侧栏的「关闭」按钮和插件页的标题（用户反馈"挡视线"）。
     * 用户明确说了宁可隐藏也不要拖动，那就隐藏。
     */
    'body:has([data-sidebar-right-panel][data-sidebar-right-open]) #dsh-rail-btn,',
    'body:has([data-plugin-panel]) #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /*
     * 同一件事的**老 WebView 兜底**（2026-10-27，和设置弹窗那次同一个根因）：
     * 上面两条用 `:has()`，Chrome 105 以下整条规则被丢弃 ——
     * 于是右侧栏/插件页打开时鲸鱼照样压在关闭按钮上。
     * 属性由 JS 打（tagOverlayState()），任何版本都认。
     */
    'body[data-dsh-right-open] #dsh-rail-btn,',
    'body[data-dsh-plugin-open] #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /*
     * ⚠️ 但 0.2.2 的插件页**必须留着鲸鱼**（2026-11-05 用户报「按按钮按不出抽屉」）。
     *
     * 那个页面顶部只有「刷新 / 添加插件」，没有任何回到对话或唤出抽屉的控件：
     * 鲸鱼一藏，左上角就是一个死区 —— 用户怎么点都没反应，只能靠系统返回键。
     * 新内核的页标题（H1）在 y≈68、鲸鱼在 y=32..72，只压住标题顶部 4px，
     * 干脆再缩到 32×32（底边 64）就完全让开了。
     */
    'html[data-dsh-mobile="1"][data-dsh-v22="1"] body[data-dsh-plugin-open] #dsh-rail-btn,',
    'html[data-dsh-mobile="1"][data-dsh-v22="1"] body:has([data-plugin-panel]) #dsh-rail-btn{',
    '  display:flex!important;width:32px!important;height:32px!important;min-width:32px!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v22="1"] body[data-dsh-plugin-open] #dsh-rail-btn svg,',
    'html[data-dsh-mobile="1"][data-dsh-v22="1"] body:has([data-plugin-panel]) #dsh-rail-btn svg{',
    '  width:18px!important;height:18px!important;',
    '}',
    /*
     * 头部左侧已经有 DSH 自己的图标（用户手机上是一枚方形鲸鱼徽标）时，
     * 我们的浮动鲸鱼就**让位**：那个图标由 JS 接管成抽屉开关（见 patchHeaderLeading）。
     * 两个图标叠在同一个像素位置，用户看到的就是"畸形"，点下去还得分不清点到了谁。
     */
    'html[data-dsh-mobile="1"][data-dsh-v22real="1"] body[data-dsh-header-lead="1"] #dsh-rail-btn{',
    '  display:none!important;',
    '}',
    /*
     * ── 0.2.1-rc.x（data-dsh-v21=1）：自己把它做成覆盖式抽屉 ────────────────
     *
     * 新内核 0.2.2 的侧栏是 [data-sidebar-drawer] 抽屉，交给 DSH 自己就行；
     * 但 0.2.1-rc.x（npm 上 latest 那一档、也是用户机器上实际在跑的那一档）
     * 侧栏仍是**栅格里的常驻列**：收起 = 56px 图标轨，展开 = 280px 挤在旁边。
     * 而我们把栅格钉成 `0px 1fr 0px` → 那一列宽度为 0：
     *   · 图标轨被裁掉，用户看到左上角一片死区；
     *   · DSH 的「打开侧边栏」按钮也在里面（0×0），点什么都没反应。
     * 这就是 2026-11-05 用户报的「按按钮打不开抽屉 / 抽屉节点在但点不动」。
     *
     * 处理：把它从栅格里拿出来，改成 fixed 覆盖层（和 0.1.x 的抽屉同一套手感），
     * 开合仍由 body[data-dsh-rail-hidden] 表达 —— 我们的点击逻辑只认这一个真相。
     */
    'html[data-dsh-mobile="1"][data-dsh-v21="1"] [data-slot="sidebar"]{display:contents!important;}',
    'html[data-dsh-mobile="1"][data-dsh-v21="1"] [data-slot="sidebar"] > *{',
    '  position:fixed!important;left:0;top:0;bottom:0;height:100%!important;',
    '  width:280px!important;max-width:82vw!important;min-width:0!important;',
    '  z-index:900!important;overflow:hidden!important;',
    '  background:var(--dsw-alias-bg-base,#0b0e13)!important;',
    '  box-shadow:0 0 24px rgba(0,0,0,.35);',
    '  transition:transform .24s cubic-bezier(.4,0,.2,1);',
    '  transform:none;visibility:visible!important;',
    '}',
    'html[data-dsh-mobile="1"][data-dsh-v21="1"] body[data-dsh-rail-hidden="1"] [data-slot="sidebar"] > *{',
    '  transform:translateX(-103%);',
    '}',
    /*
     * v21 上鲸鱼必须是"抽屉开 → 藏，抽屉关 → 显"（合上就靠它再打开）。
     *
     * ⚠️ 不能沿用上面那条 `body:has([data-dsh-frame]:not([data-sidebar-collapsed]))`：
     * 0.2.1 的侧栏是常驻列，**内容一旦展开就一直保持展开**（我们只把它滑出屏幕），
     * 于是 `[data-sidebar-collapsed]` 永远不存在 → 鲸鱼永远被判"抽屉开着"而隐藏，
     * 用户收回抽屉后就再也点不开（2026-11-05 用户报「收回去之后按钮不会出来了」）。
     */
    'html[data-dsh-mobile="1"][data-dsh-v21="1"] body:not([data-dsh-rail-hidden="1"]) #dsh-rail-btn,',
    'html[data-dsh-mobile="1"][data-dsh-v21="1"] body[data-dsh-plugin-open]:not([data-dsh-rail-hidden="1"]) #dsh-rail-btn{',
    '  display:none!important;',
    '}',
  ].join('\n');

  function ensureStyle() {
    var s = document.getElementById('dsh-mobile-style');
    if (!s) {
      s = document.createElement('style');
      s.id = 'dsh-mobile-style';
      (document.head || root).appendChild(s);
    }
    if (s.textContent !== CSS) s.textContent = CSS;   // 便于迭代时更新样式
  }

  function isSettingsDialog(el) {
    if (!el || !el.getAttribute || el.getAttribute('role') !== 'dialog') return false;
    /*
     * 0.2.2 的**侧栏**本身也是一个 role=dialog 的元素，里面同样有 nav
     * （data-shortcut-modal="sidebar"、aria-label="导航"）。
     * 不排除它就会被当成设置弹窗改成「整屏列表 → 详情」两态，
     * 用户看到的现象正是「会话列表抽屉没了、只剩几个菜单项」（2026-11-05 报障）。
     */
    if (el.getAttribute('data-shortcut-modal') === 'sidebar') return false;
    if (el.getAttribute('aria-label') === '导航') return false;
    /*
     * 0.2.2 里**设置弹窗交给 DSH 自己**（2026-11-05 用户要求「先改回去」）。
     * 0.2.2 本来就为窄屏重排过设置页，我们那套「列表 → 详情」按新结构怎么改都会
     * 把三栏挤成三条空栏；先别动它，保证"点进去能看见东西"。
     *
     * ⚠️ 判据必须用 **v22real**（真 0.2.2+），不能用 v22（2026-11-26 用户报障）：
     * 0.2.1-rc.x 也带 data-slot="sidebar"（v22=1），但它**没有** data-sidebar-drawer
     * （v21=1），设置弹窗是旧两栏结构、没有 ≤767px 窄屏适配 —— 交还给原生后
     * 右栏在手机上塌成一字一行（0.4.10.1 设置面板布局塌陷的根因）。
     * v21 外壳继续走我们自己的「列表 → 详情」两态。
     */
    if (document.documentElement.getAttribute('data-dsh-v22real') === '1') return false;
    return el.querySelector(':scope > nav') !== null;
  }

  function settingsDialog() {
    var ds = document.querySelectorAll('[role="dialog"]');
    for (var i = 0; i < ds.length; i++) {
      if (isSettingsDialog(ds[i])) {
        // 顺手打标记：CSS 那套 ::has() 之外的兜底靠这个属性（见 tagSettingsDialogs）
        if (!ds[i].hasAttribute('data-dsh-settings')) ds[i].setAttribute('data-dsh-settings', '1');
        return ds[i];
      }
    }
    /*
     * 真 0.2.2+（v22real）：设置弹窗不再打 data-dsh-settings（版式交还 DSH 原生），
     * 但**本机入口还得注入** —— 否则「API Key / 手机权限」在设置里彻底消失，
     * 用户就再也进不去手机控制这些页面了。
     * 这里只负责"找到那个设置弹窗"，不动它的任何样式。
     *
     * ⚠️ 整个第二段只在 v22real 下生效：0.2.1-rc.x（v21=1）的设置弹窗
     * 已经在上一段被 isSettingsDialog 接管，不能在这里被打 data-dsh-page
     * （那套「不透明底色 + 原生版式」是给 0.2.2 的新结构准备的）。
     */
    if (document.documentElement.getAttribute('data-dsh-v22real') !== '1') return null;
    for (var k = 0; k < ds.length; k++) {
      var d = ds[k];
      if (d.getAttribute('data-shortcut-modal') === 'sidebar') continue;
      if (d.getAttribute('aria-label') === '导航') continue;
      if (d.querySelector(':scope > nav')) {
        /*
         * 只打一个纯样式标记（2026-11-05）：0.2.2 的设置页是半透明面板，
         * 底下的聊天壁纸会透上来，插件/模型这些页面的文字直接糊在图上。
         * 标出来后由 CSS 给它铺不透明底色，版式仍然完全交给 DSH 原生。
         */
        if (!d.hasAttribute('data-dsh-page')) d.setAttribute('data-dsh-page', '1');
        return d;
      }
    }
    return null;
  }

  /**
   * 给"设置弹窗"打上 `data-dsh-settings="1"`。
   *
   * <h3>为什么需要</h3>
   * 选中设置弹窗的 CSS 用的是 `:has(> nav)`，那要 Chrome 105+。
   * 老 WebView（用户的 iQOO Neo3 就是）上这批规则**整段静默失效**，
   * 弹窗退回原生两栏布局、右栏被挤成一字一行的竖条。
   * 属性选择器任何版本都认，所以用 JS 把"哪个是设置弹窗"直接标出来。
   *
   * <h3>为什么挂在 MutationObserver 回调里同步做（不去抖）</h3>
   * 弹窗弹出来晚一帧加工，就能看到原生布局闪一下。
   * 平时一次 querySelector 就返回 null（页面上没有被标记的 dialog），成本可忽略。
   */
  function tagSettingsDialogs() {
    try {
      if (!document.querySelector('[role="dialog"]:not([data-dsh-settings])')) return;
      var all = document.querySelectorAll('[role="dialog"]:not([data-dsh-settings])');
      for (var i = 0; i < all.length; i++) {
        if (isSettingsDialog(all[i])) all[i].setAttribute('data-dsh-settings', '1');
      }
    } catch (e) { }
  }

  /**
   * 把"右侧栏/插件页是不是开着"写进 body 属性，供老 WebView 兜底用。
   *
   * <p>对应 CSS 里 `body[data-dsh-right-open] #dsh-rail-btn{display:none}` ——
   * 原来那条靠 `:has()`，Chrome 105 以下会被整条丢弃（鲸鱼又压到关闭按钮上）。
   */
  function tagOverlayState() {
    try {
      var b = document.body;
      if (!b) return;
      var hit = document.querySelector('[data-plugin-panel],[data-sidebar-right-panel][data-sidebar-right-open]');
      var right = !!hit && hit.hasAttribute('data-sidebar-right-panel');
      var plug = !!hit && !right;
      var dlgOpen = !!document.querySelector('[role="dialog"]:not([data-shortcut-modal="sidebar"]):not([aria-label="导航"])');
      var drawerOpen = !!document.querySelector('[data-dsh-frame]:not([data-sidebar-collapsed])');
      if (right) b.setAttribute('data-dsh-right-open', '1');
      else if (b.hasAttribute('data-dsh-right-open')) b.removeAttribute('data-dsh-right-open');
      if (plug) b.setAttribute('data-dsh-plugin-open', '1');
      else if (b.hasAttribute('data-dsh-plugin-open')) b.removeAttribute('data-dsh-plugin-open');
      if (dlgOpen) b.setAttribute('data-dsh-dialog-open', '1');
      else if (b.hasAttribute('data-dsh-dialog-open')) b.removeAttribute('data-dsh-dialog-open');
      if (drawerOpen) b.setAttribute('data-dsh-drawer-open', '1');
      else if (b.hasAttribute('data-dsh-drawer-open')) b.removeAttribute('data-dsh-drawer-open');
    } catch (e) { }
  }

  function injectBackButton(dlg) {
    var content = dlg.querySelector(':scope > div');
    if (!content) return;
    if (content.querySelector('[data-dsh-back]')) return;
    var header = content.firstElementChild;
    if (!header) return;
    var btn = document.createElement('button');
    btn.setAttribute('data-dsh-back', '1');
    btn.type = 'button';
    btn.textContent = '‹ 设置';
    btn.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      root.setAttribute('data-dsh-view', 'list');
    }, true);
    header.insertBefore(btn, header.firstChild);
  }

  /**
   * 在分类列表的标题行放一个「返回」按钮，用于**关闭整个设置弹窗**回到主界面。
   *
   * 为什么必须补这个：原弹窗的关闭按钮（✕）位于右侧内容区的头部，
   * 而列表态下右侧内容被我隐藏了 —— 于是点开设置后没有任何出口。
   * 这里复用它：找到那个关闭按钮并替用户点一下。
   */
  function injectCloseButton(dlg) {
    var nav = dlg.querySelector(':scope > nav');
    if (!nav || nav.querySelector('[data-dsh-close]')) return;
    var titleRow = nav.firstElementChild;
    if (!titleRow) return;

    var btn = document.createElement('button');
    btn.setAttribute('data-dsh-close', '1');
    btn.type = 'button';
    btn.textContent = '返回';
    btn.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var all = dlg.querySelectorAll('button');
      for (var i = 0; i < all.length; i++) {
        // 原关闭按钮的文字藏在隐藏 label 里，兼容中英文 locale
        var txt = (all[i].textContent || '') + ' ' + (all[i].getAttribute('aria-label') || '');
        if (/关闭|close/i.test(txt) && !all[i].hasAttribute('data-dsh-close')) { all[i].click(); return; }
      }
      // 兜底：多数弹窗支持 Esc 关闭
      document.dispatchEvent(new KeyboardEvent('keydown',
        { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true }));
    }, true);
    titleRow.appendChild(btn);
  }

  /**
   * 在 DSH 设置页的分类列表末尾追加本机的两项入口
   * （「API Key」和「手机权限」，都带线条小图标）
   * 通过 JS 桥（window.DshAndroid）打开本 App 的原生设置对话框。
   *
   * 存在的意义：这样 App 顶部那条状态栏就能**完全隐藏**，不再常年遮挡视野，
   * 同时又不会让人找不到设置入口。
   */
  function injectAppSettingsEntry(dlg) {
    var nav = dlg.querySelector(':scope > nav');
    if (!nav) return;
    var selected = nav.querySelector(':scope > div > button[aria-current="true"]');
    var navList = selected ? selected.parentElement : nav.querySelector('[data-td6-part="list"],[class*="_navList"]');
    if (!navList && !dlg.hasAttribute('data-td6')) navList=nav.lastElementChild;
    if (!navList || navList.querySelector('[data-dsh-appsettings]')) return;

    /*
     * ⚠️ 必须拿**未选中**的原生按钮当模板。
     *
     * 原来用的是 navList.querySelector('button') —— 那是**第一个**按钮，
     * 而它通常正是当前选中的那一项，className 里带着 VOzbGW_active。
     * 于是我们追加的每一行都继承了"选中"样式：
     * 四个入口**永远全部高亮**（实测 bg=rgb(67,69,74)，而未选中的原生项是透明的），
     * 用户看到的就是"没点它们也亮着，颜色还和原生不一样"。
     *
     * 修法：优先找一个不带 active 的原生按钮；实在找不到，就把 active 那一段剥掉。
     */
    var protoCls = '';
    var protoBtn = null;
    var btns = navList.querySelectorAll('button');
    for (var i = 0; i < btns.length; i++) {
      if (!/active|select|current|checked/i.test(String(btns[i].className))) {
        protoCls = String(btns[i].className);
        protoBtn = btns[i];
        break;
      }
    }
    if (!protoCls && btns.length) {
      protoCls = String(btns[0].className).split(/\s+/).filter(function (c) {
        return c && !/active|select|current|checked/i.test(c);
      }).join(' ');
      protoBtn = btns[0];
    }

    /*
     * 简易白色线条图标（24×24 网格，跟着文字颜色走）。
     *
     * 为什么要自己画：原生分类前面都带一个线条小图标，我们之前注入的入口是**纯文字**，
     * 混在原生列表里一眼就能看出"这不是原生的"。
     * 这里用最省的办法对齐 —— **克隆一个原生按钮**（连它的 svg 一起），
     * 再把 svg 里的路径换成我们的，于是尺寸/描边/颜色自动跟原生一致，
     * 也不用去猜它的 CSS Module 类名。
     */
    /*
     * ⚠️ 坐标系必须和原生一致：原生这些图标是 **16×16 网格**、描边 1.3，
     * 而我们最初画在 24×24 上 —— 塞进 16px 的 svg 里，描边会被缩成 ~1.07px、
     * 图形也偏小，于是"大小和粗细跟别的不统一"（用户一眼就看出来了）。
     * 现在统一画在 16×16 上，描边沿用原生的（CSS 给，不用自己设）。
     */
    var ICON_CONTAINER = '<path d="M8 2.2 13.5 5.2v5.6L8 13.8 2.5 10.8V5.2L8 2.2Z"/>'
      + '<path d="M2.5 5.2 8 8.2l5.5-3M8 8.2v5.6"/>';
    var ICON_KEY = '<circle cx="8" cy="4.6" r="2.5"/>'      // 竖着的钥匙：上面是空心钥匙柄
                 + '<path d="M8 7.1v7.3"/>'                  // 杆
                 + '<path d="M8 10.4h2.9"/>'                 // 齿
                 + '<path d="M8 12.6h2.2"/>';
    var ICON_PHONE = '<rect x="4.7" y="1.9" width="6.6" height="12.2" rx="1.7"/>'
                   + '<path d="M6.9 3.7h2.2"/>';

    function addEntry(attr, label, jsMethod, iconPath) {
      var btn;
      if (protoBtn) {
        // 克隆原生项：拿到它的 svg 小图标与完全同款的排版
        btn = protoBtn.cloneNode(true);
        btn.removeAttribute('id');
        var texts = btn.querySelectorAll('*');
        var labelEl = null;
        for (var j = 0; j < texts.length; j++) {
          if (texts[j].children.length === 0 && (texts[j].textContent || '').trim()) {
            labelEl = texts[j];
          }
        }
        if (labelEl) labelEl.textContent = label;
        else btn.textContent = label;

        var svg = btn.querySelector('svg');
        if (svg && iconPath) {
          /*
           * ⚠️ **不要**去改 viewBox / stroke-* —— 克隆来的 svg 本来就是
           * 16×16 网格、描边 1.3、颜色由 CSS（class）给。
           * 我们只要把路径换成同样画在 16×16 网格上的，尺寸/粗细/颜色
           * 就自动和原生分类完全一致。
           */
          /*
           * ⚠️ 描边必须写在**我们自己的 <g> 上**。
           * 原生的 svg 虽然写着 stroke-width=1.3，但它的路径是**填充型**的
           * （computed stroke 是 none）—— 我们塞进去的是线条路径，光靠继承会
           * 什么都画不出来（实测：图标整个消失）。
           * 包一层 <g> 显式给 stroke/stroke-width，颜色用 currentColor 跟文字一致。
           */
          svg.innerHTML = '<g fill="none" stroke="currentColor" stroke-width="1.3"'
                        + ' stroke-linecap="round" stroke-linejoin="round">'
                        + iconPath + '</g>';
        }
      } else {
        // 拿不到原生模板就退回纯文字（至少不会崩）
        btn = document.createElement('button');
        btn.type = 'button';
        if (protoCls) btn.className = protoCls;
        btn.textContent = label;
      }
      btn.setAttribute(attr, '1');
      btn.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        /*
         * 刻意**不关闭**设置弹窗。
         *
         * 我一开始想"先关掉再打开本机页面，免得退出后掉回原生分类"，
         * 但那是基于猜测做的，用户立刻指出不对：关掉之后从本机页面返回，
         * 人落在"侧边栏还开着的对话页"，而不是刚才那个设置页 —— 更迷失。
         *
         * 正确做法是让弹窗留着，返回时回到**分类列表**这一层
         * （见下面的 restoreListOnReturn）。
         */
        markPendingReturn();
        if (window.DshAndroid && window.DshAndroid[jsMethod]) {
          window.DshAndroid[jsMethod]();
        }
      }, true);
      navList.appendChild(btn);
    }

    /*
     * 点了本机入口之后，从那个页面返回时要把设置弹窗恢复到**分类列表**这一层。
     *
     * 为什么需要：这些入口不是 DSH 自己的分类，点它们不会改变弹窗的"当前分类"。
     * 而本机页面抢走前台再交还时，DSH 的弹窗可能已经落到某个原生分类的内容页上，
     * 于是用户看到的是"进去转一圈、退出却停在一个原生设置页"。
     * 回到 list 态就对了。
     */
    function markPendingReturn() {
      try {
        root.setAttribute('data-dsh-view', 'list');
        var t = every(function () {
          if (document.visibilityState !== 'visible') return;
          root.setAttribute('data-dsh-view', 'list');
          scheduleApply();
          clearInterval(t);
        }, 200);
        setTimeout(function () { clearInterval(t); }, 60000);
      } catch (e) { /* 忽略 */ }
    }

    /*
     * 本机入口收成两个（用户要求）：
     *   · 容器启动项 —— 容器模式、终端修复、历史备份、外观、网络与 API Key 集中入口
     *   · 手机权限 —— 手机控制/白名单/插件市场/常驻服务/内核升级/桌面图标
     * 并且**去掉所有「（本机）」后缀** —— 混在原生分类里那一截括号最显杂乱。
     */
    addEntry('data-dsh-appsettings', '容器启动项', 'openAppSettings', ICON_CONTAINER);
    addEntry('data-dsh-phoneperm', '手机权限', 'openPhonePerm', ICON_PHONE);
  }

  /**
   * 宽屏（平板）：把"只剩图标轨道"的侧边栏展开成**完整会话列表**。
   *
   * <h3>为什么需要它</h3>
   * 真机实测（wm size 1600x2560 + density 320 → 逻辑宽 800dp，也就是绝大多数
   * 平板竖屏的那一档）：
   *   · DSH 把侧边栏渲染成 **56px 的图标轨道**，里面只有
   *     新建会话 / 插件 / 添加工作区 / 搜索会话 / 设置 五个图标；
   *   · **会话行根本没进 DOM**（`[role="treeitem"]` 数量为 0）——
   *     不是"被藏起来了"，纯 CSS 救不回来；
   *   · 于是用户连"怎么换会话"都找不到（用户反馈的原话就是这个）。
   *
   * 而在 **1707dp** 下同一份代码会渲染 280px 的侧边栏 + 5 条会话行 ——
   * 所以这是 DSH 自己的**宽度断点**行为，不是"状态被收起了"
   * （localStorage 里也没有任何 sidebar 展开/收起 的键，我们扒过）。
   *
   * <h3>怎么展开的</h3>
   * 侧边栏里有一个 `aria-label="打开侧边栏"` 的按钮，大小是 **0×0**（看不见），
   * 但**点它有效**：实测点一下侧边栏立刻 56 → 280，会话行 0 → 5。
   * 这是 DSH 自己的开关，跟着它走最稳 —— 不自己去改它的布局和状态机。
   *
   * <h3>为什么最多只点 3 次、而且成功一次就收手</h3>
   * 用户手动收起侧边栏是**有意的**，不能每次 DOM 变动都把它抢回来
   * （那会变成"我一收它就弹回来"）。所以：成功展开一次就永久收手；
   * 万一 DSH 渲染时序把它弹回去，最多再补 2 次。
   */
  var sidebarExpandTries = 0;

  function patchSidebarExpanded() {
    if (W.__dshExpandDone) return;
    // 手机上抽屉本来就该是收起的（那是另一方 patchSidebar 的活），这里退出
    if (narrowNow()) { W.__dshExpandDone = true; return; }

    var side = document.querySelector('[class*="sidebarCol"]');
    if (!side) return;                      // 还没渲染出来，下次 apply 再看

    var wide = side.getBoundingClientRect().width >= 200;
    var rows = document.querySelectorAll('[role="treeitem"]').length;
    if (wide || rows > 0) {                 // 已经是完整侧边栏了
      W.__dshExpandDone = true;
      return;
    }
    if (sidebarExpandTries >= 3) { W.__dshExpandDone = true; return; }

    var b = null;
    var bs = side.querySelectorAll('button');
    for (var i = 0; i < bs.length; i++) {
      if ((bs[i].getAttribute('aria-label') || '') === '打开侧边栏') { b = bs[i]; break; }
    }
    if (!b) return;                         // 这一档没有这个按钮，下次再说

    sidebarExpandTries++;
    b.click();
    if (sidebarExpandTries >= 3) W.__dshExpandDone = true;
  }

  /**
   * 手机（窄屏）：DSH 的"折叠"态仍然占 56px 宽（图标轨道）。
   * 按用户要求参考 DeepSeek C 端：查看工作界面时隐藏侧边栏，点左上角鲸鱼再唤出。
   * 做法：把折叠态真正收到 0 宽，并浮出一个鲸鱼按钮调用 DSH 自己的切换逻辑。
   *
   * （平板走的是上面 patchSidebarExpanded —— 方向正好相反：大屏要常驻。）
   */
  function patchSidebar() {
    var side = document.querySelector('[class*="sidebarCol"]') || document.querySelector('[data-slot="sidebar"]');
    if (!side || !document.body) return;
    var frame = side.parentElement;
    if (frame) frame.setAttribute('data-dsh-frame', '1');   // 供 CSS 定位/加动画
    var collapsed = !!side.querySelector('[class*="collapsed"]');

    /*
     * ⚠️ 第七轮那个"按 DSH 按钮标签反向镜像状态"的 observer 与轮询已**删除**。
     *
     * 逐帧实测（tools/rail-who-moves.js）证明 DSH 的按钮标签**跟画面不对应**：
     * 点它标签会翻转，但抽屉 tx 恒为 0（一动不动）。
     * 于是"按标签写我们的属性"会把画面**写反** ——
     * 用户点侧边栏的关闭按钮时 DSH 把标签改成「收起」，我们据此把抽屉**打开**，
     * 这就是他报的"关不掉"。
     *
     * 现在状态只有一份：`body[data-dsh-rail-hidden]`，由 requestRail 直接写。
     * 没有第二个写者，也就不会有互相覆盖。
     */

    /*
     * 清掉旧版补丁遗留在内联样式上的 !important —— 重新注入（不刷新页面）时，
     * 内联样式会盖过新 CSS，导致"改了却没效果"。
     */
    side.style.removeProperty('width');
    side.style.removeProperty('min-width');
    side.style.removeProperty('overflow');
    side.style.removeProperty('display');
    if (frame) frame.style.removeProperty('grid-template-columns');

    if (!document.getElementById('dsh-rail-btn')) {
      var btn = document.createElement('button');
      btn.id = 'dsh-rail-btn';
      btn.type = 'button';
      btn.setAttribute('aria-label', '显示侧边栏');
      /*
       * 图标（2026-11-05 用户要求"换回鲸鱼"）：
       * 0.2.2 侧栏那个按钮的图标换成了"面板"方块，再复用它就变味了。
       * 真正的鲸鱼是顶栏 logo 里那只（[data-slot="sidebar.brand.mark"] svg），
       * 直接克隆它的 svg 塞进来 —— 尺寸、描边、颜色都跟原生一致。
       */
      var whale = document.querySelector('[data-slot="sidebar.brand.mark"] svg')
               || document.querySelector('[data-slot*="brand.mark"] svg');
      if (whale) {
        btn.innerHTML = '';
        var clone = whale.cloneNode(true);
        clone.setAttribute('width', '24');
        clone.setAttribute('height', '18');
        btn.appendChild(clone);
      } else {
        var orig = side.querySelector('button[aria-label*="侧边栏"], button[aria-label*="sidebar" i]');
        if (orig && orig.innerHTML) {
          btn.innerHTML = orig.innerHTML;   // 兜底：老版本没有品牌标记
        } else {
          btn.innerHTML = '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="18" height="16" rx="2"/><line x1="9" y1="4" x2="9" y2="20"/></svg>';
        }
      }
      btn.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        /*
         * ★ 纯委托（第五轮定稿）：状态权威只有 DSH 一个。
         *
         * 历次踩的坑都指向同一件事 —— **我们不该自己去改状态**：
         *   · 第一版"先乐观置位 requestRail(false)，再当场找 DSH 按钮点击"：
         *     写 railExplicitShowUntil 把自动同步挡掉 600ms，DSH 随后的展开
         *     反而没人跟进，状态停在收起（真机实测 800ms 后仍是收起 ❌）；
         *   · 现在 requestRail 自己就负责"去点 DSH 的正确按钮"
         *     （见 requestRail 的第四轮说明），所以这里只需要调用它。
         */
        requestRail(false, true);
      }, true);
      /*
       * 长按鲸鱼 = 打开本 App 的「手机权限」页（2026-11-05 加的兜底入口）。
       *
       * 为什么需要：0.2.2 的设置弹窗版式交还 DSH 原生之后，本机入口只能靠注入那两项，
       * 万一注入失败（DSH 又换结构），用户就再也进不去手机控制/白名单这些页面。
       * 长按不占视觉、不跟任何原生控件抢位置，是最稳的一条后路。
       */
      (function () {
        var t = 0;
        btn.addEventListener('pointerdown', function () {
          t = setTimeout(function () {
            t = 0;
            btn.__dshLongPress = true;
            try { window.DshAndroid && window.DshAndroid.openPhonePerm(); } catch (e) { }
          }, 650);
        }, true);
        var cancel = function () { if (t) { clearTimeout(t); t = 0; } };
        btn.addEventListener('pointerup', cancel, true);
        btn.addEventListener('pointercancel', cancel, true);
        btn.addEventListener('pointerleave', cancel, true);
      })();
      document.body.appendChild(btn);
    }

    /*
     * ★★★ 冷启动初始态（本次线上报障的修复点）。
     *
     * 【现象】新装/冷启动后一进应用就是**一个大开着的侧边栏**（只有图标那一列），
     *   主界面被挤到右边，看着像"卡在一个陌生界面"。
     *
     * 【触发条件】仅冷启动（进程首次进入）；之后手动开关都正常。
     *
     * 【根因】CSS 的判据是 `body:not([data-dsh-rail-hidden="1"]) [class*=sidebarCol]{
     *   transform:none }` —— 属性**不存在**就等于"展开"。
     * 而启动时没有任何代码写过这个属性，原来负责写它的
     * `syncDshLabelToRail()` 是这么找按钮的：
     *     findRailToggle(!hiddenNow)   // hiddenNow=false → 找「打开侧边栏」
     * 偏偏「打开侧边栏」按钮被我们自己的 CSS 设成了 `display:none`，
     * querySelector 找不到 → 函数直接返回 false → **属性从来没被写** → 抽屉以展开态启动。
     * （这也是"隐身按钮"这个设计带来的副作用：状态同步依赖一个不可见的按钮。）
     *
     * 【修法】不再依赖找按钮：冷启动时由补丁**直接确定初始态 = 收起**，
     * 这正是本 App 的手机端设计（先看对话，点左上角鲸鱼唤出抽屉）。
     * 用模块级一次性标记，避免每次 apply() 都把用户手动打开的抽屉强行关掉。
     */
    initRailOnce();

  }

  /**
   * 冷启动只做一次：把抽屉的初始态定为**收起**。
   *
   * 详见调用处（patchSidebar 里）的根因说明：
   * 属性"不存在"就等于展开，而启动时没人写过它，于是以展开态启动。
   *
   * 用一次性标记而不是"每次 apply 都写"：
   * apply() 会因为 DOM 变化被反复调用，若每次都写 '1'，
   * 用户手动打开抽屉后会被下一次 apply 又关掉（那是另一种 bug）。
   */
  function initRailOnce() {
    if (W.__dshRailInit) return;
    W.__dshRailInit = true;
    try {
      document.body.setAttribute('data-dsh-rail-hidden', '1');
      railDiag('冷启动初始态 → 收起');
    } catch (e) { }
  }

  /**
   * 把 **DSH 的按钮标签**对齐到我们这份真相（方向是"真相 → DSH"，不是反过来）。
   *
   * 为什么方向不能反：逐帧实测（tools/rail-who-moves.js）证明 DSH 的标签
   * 跟画面不对应 —— 点它的按钮，标签翻转但抽屉 tx 恒为 0。
   * 若按标签写我们的属性，就会把画面写反（"关不掉"就是这么来的）。
   *
   * 只在标签确实与目标不符时才点，避免把 DSH 的状态翻反。
   */
  function syncDshLabelToRail() {
    try {
      var hiddenNow = document.body.getAttribute('data-dsh-rail-hidden') === '1';
      // 想要"收起" → DSH 的按钮应显示「收起侧边栏」；反之显示「打开侧边栏」
      var mismatched = findRailToggle(!hiddenNow);
      if (mismatched) {
        var prev = railDelegating;
        railDelegating = true;
        try { mismatched.btn.click(); } finally { railDelegating = prev; }
        return true;
      }
    } catch (e) { }
    return false;
  }

  /**
   * 抽屉状态的"闩锁"。
   *
   * 为什么必须有：DSH 收起的**过程**并不是直接加上 collapsed，而是
   *   1) 先摘掉 collapsed、换成 fading（淡出，约 160ms）
   *   2) 动画结束后才加上 collapsed + railIn
   * 如果期间我们照着类名去同步状态，就会在 (1) 阶段误判成"已经展开了"，
   * 把 data-dsh-rail-hidden 撤掉 —— 抽屉于是从半路弹回来，
   * 等 (2) 到了又缩回去。逐帧实测到的正是这个：
   *   t=227 translateX(-247) → t=277 (-207) → t=392 (-23) → 再滑到 -280
   * 用户看到的就是"已经关上的侧边栏又跳出来抽搐一下"。
   *
   * 所以：用户动作（点鲸鱼 / 点收起 / 自动收起）之后的一小段时间内，
   * **不跟随** DSH 的中间态类名，锁住我们自己的状态；
   * 等过渡结束（闩锁过期）再按最终类名校准。
   */
  var railLatchUntil = 0;
  /**
   * 「用户刚刚明确要求展开抽屉」的窗口。
   *
   * 与 {@link railLatchUntil} 的区别（这个区分是本 bug 的关键）：
   *   · railLatchUntil —— 防止**自动同步**被收起动画的中间态骗到（防"抽搐"）；
   *   · railExplicitShowUntil —— 用户明确点了展开时，让自动同步**先别管**。
   * 早先把两者混为一个，结果防抽搐的那道也把用户的操作挡住了，
   * 表现就是"收起后马上再点开 → 又被压回收起"（用户报的"回弹"）。
   */
  var railExplicitShowUntil = 0;

  /**
   * 诊断记录（`window.__dshRailDiag`）。
   *
   * 用户报："打开历史对话侧边栏，点右侧空白处想回对话，侧边栏莫名其妙又弹出来。"
   *
   * <h3>排查过程（三轮，前两轮都改错了地方，留个记录）</h3>
   * <ol>
   *   <li><b>第一轮</b>：判据是"祖先链里有 centerCol 才算点对话区"。
   *       真机发现抽屉右侧常盖着**不属于 centerCol 的浮层**（提示卡），
   *       于是判据为假 → 什么都不做 → 抽屉不收。已改成按"侧边栏右边缘之右"判定。</li>
   *   <li><b>第二轮</b>：监听器只挂在 `document` 捕获阶段。
   *       真机探针（tools/rail-diagnose.js）显示那个位置的元素是
   *       **卡片里的按钮**，按钮自己 `stopPropagation` → 事件到不了 document
   *       → 我们收不到。已加挂 `window` 捕获阶段（最先执行）。</li>
   *   <li><b>第三轮</b>：之前为了"不依赖猜对原因"加过一个**500ms 强制保持收起**
   *       的观察器，结果它把**用户自己再点开**也按回去了 —— 用户看到的"回弹"
   *       其实是它造成的。已整个删除。</li>
   * </ol>
   * 现在这里只剩诊断记录，不再有会误伤用户操作的兜底。
   */
  W.__dshRailDiag = [];
  function railDiag(what) {
    try {
      /*
       * 记录调用栈（前 4 帧）。
       * 为什么要带栈：曾经看到一条"多余的收起"却查不出是谁发起的 ——
       * 光有时间戳和动作名，只能靠猜；带上栈就是可证的事实。
       */
      var st = '';
      try {
        var e = new Error();
        if (e.stack) {
          st = e.stack.split('\n').slice(2, 6)
                .map(function (s) { return s.trim().replace(/^at\s+/, '').slice(0, 60); })
                .join(' ← ');
        }
      } catch (e2) { }
      W.__dshRailDiag.push(Date.now() + ' ' + what + (st ? '  @' + st : ''));
      if (W.__dshRailDiag.length > 40) W.__dshRailDiag.shift();
    } catch (e) { }
  }

  /**
   * 「我们正在派发自己合成的点击」标志 —— **只在 `b.click()` 那一瞬为真**。
   *
   * ⚠️ 声明位置必须在这一层（IIFE 体内，与 requestRail / requestRailInner 同级）。
   * 踩过的坑：我把它挪"出去"时挪错了地方，落进了 patchWindowTapToCloseRail 内部的
   * 匿名函数里（depth=2），而使用它的 requestRailInner 在 depth=1 ——
   * 于是赋值时抛 `railDelegating is not defined`，被 catch 吞掉，
   * 表现就是"点了鲸鱼抽屉滑出来但内容还是窄轨道"，且**日志里看不出是异常**。
   * （那次之所以难查：异常信息当时也没打进诊断。）
   *
   * 它拦住的是"我们自己合成的那一击再次进入 click 监听器"这个环
   * （requestRailInner → 点按钮 → HTMLDocument 监听器 → requestRailInner）。
   * 用同步标志而不是时间窗口：合成点击同步派发，置位→click→复位 就够；
   * 真实用户事件都在之后的事件循环里，那时标志早已复位，不会误伤。
   */
  var railDelegating = false;

  /**
   * 抽屉收起后，隔多久才去点 DSH 的按钮让它把内容缩成窄轨（毫秒）。
   *
   * <p>260ms 是滑动时长，多留 40ms 余量：必须等**滑完**再重排，
   * 否则内层内容会在画面里跟着变 —— 那正是用户看到"两个抽屉"的样子。
   */
  var RAIL_FLIP_CLOSE_MS = 300;

  /**
   * 抽屉展开前，先在屏幕外把内容渲染好再滑进来所需的等待（毫秒）。
   *
   * <p>DSH 那一次同步重渲染实测 50–100ms（还会阻塞主线程），90ms 够它落完；
   * 太短会滑进来一个"空的窄抽屉"，太长用户会觉得点了没反应。
   */
  var RAIL_FLIP_OPEN_MS = 90;

  /** 上面那两个延时共用的定时器句柄（连点两下时要能取消上一次）。 */
  var railFlipTimer = 0;

  /**
   * 抽屉动画期间的"别来抢主线程"截止时刻（毫秒时间戳）。
   *
   * <h3>为什么需要（用户报：大对话时拉抽屉卡死/闪退）</h3>
   * 抽屉是纯 transform 的合成层动画 —— 本身几乎不花主线程。
   * 真正抢主线程的是**我们自己的重排工作**：`MutationObserver(整页)` →
   * `scheduleApply` → `apply()` 里那一串 patch 函数。
   * 平时这没事（150ms 去抖），但拉抽屉时 DSH 会同步重渲染侧边栏内容，
   * 一次会话很多、或者当前会话很长时，这些变更会连着触发 apply()，
   * 正好压在动画帧上 → 掉帧成幻灯片；主线程被占满时用户就"拉不出来"。
   *
   * <p>所以：动画窗口内**不跑 apply**，等落定再补一次。补的那一次一定跑，
   * 只是晚 300ms 左右 —— 那 300ms 里界面本来就在动，用户看不出差别。
   */
  var railSettleAt = 0;

  /** 抽屉动画结束后多久才允许 apply 补跑（毫秒）。 */
  var RAIL_SETTLE_PAD_MS = 340;

  /**
   * 抽屉滑动的**帧率体检**（诊断用，只在内存里，界面零开销）。
   *
   * <p>为什么要量：这台机器上复现不了"大对话 + 拉抽屉卡死"（没有那么大的一轮对话），
   * 只能把尺子放进代码里 —— 用户下次说卡，读一次 `__dshRailPerf` 就知道
   * 是掉帧（worstFrameMs 大）还是根本没开始动（frames 很少）。
   *
   * @param ms 预计动画时长
   */
  function railPerfStart(ms) {
    try {
      var t0 = (window.performance || Date).now();
      var last = t0, frames = 0, worst = 0;
      var end = t0 + ms + 120;
      (function loop() {
        var now = (window.performance || Date).now();
        if (frames > 0) {
          var d = now - last;
          if (d > worst) worst = d;
        }
        last = now;
        frames++;
        if (now < end) requestAnimationFrame(loop);
        else W.__dshRailPerf = { ms: Math.round(now - t0), frames: frames, worstFrameMs: Math.round(worst) };
      })();
    } catch (e) { }
  }

  /**
   * 帧率探针（2026-10-27 用户要 120Hz 之后加的，诊断用）。
   *
   * <p>为什么要它：手机是 120Hz 屏，用户看到"帧数仅仅有 60"。60 这个数字
   * 只有两种来源 —— ① 窗口/屏幕真的跑在 60Hz（原生侧没请求高刷）；
   * ② 屏幕是 120 但界面每帧都超时（主线程被占）。rAF 的实测间隔能一眼分开：
   * ① 稳定 ~16.7ms；② 忽大忽小、`worst` 很高。
   *
   * <p>用法：`__dshFps()` → 采 1 秒，结果同时写到 `__dshFpsLast`。
   *
   * @param ms 采样时长（毫秒），默认 1000
   */
  function fpsProbe(ms) {
    var dur = ms > 0 ? ms : 1000;
    var t0 = (window.performance || Date).now();
    var last = t0, frames = 0, worst = 0, sum = 0;
    (function loop() {
      var now = (window.performance || Date).now();
      if (frames > 0) {
        var d = now - last;
        sum += d;
        if (d > worst) worst = d;
      }
      last = now;
      frames++;
      if (now - t0 < dur) requestAnimationFrame(loop);
      else {
        var avg = frames > 1 ? sum / (frames - 1) : 0;
        W.__dshFpsLast = {
          ms: Math.round(now - t0), frames: frames,
          fps: Math.round((frames - 1) * 1000 / Math.max(1, now - t0)),
          avgFrameMs: Math.round(avg * 10) / 10, worstFrameMs: Math.round(worst * 10) / 10
        };
        try { console.log('[dsh-fps] ' + JSON.stringify(W.__dshFpsLast)); } catch (e) { }
      }
    })();
    return 'sampling ' + dur + 'ms → 结果在 __dshFpsLast';
  }
  W.__dshFps = fpsProbe;

  /**
   * 请求抽屉的开/合状态。
   *
   * <h3>★ 第四轮（这一版）：不再自己改属性，改成"点 DSH 的按钮"</h3>
   *
   * 前三轮都在改 `data-dsh-rail-hidden` 这个**我们自己的**属性，然后指望
   * DSH 跟着它走。真机时间线（tools/rail-timeline.js）证明这条路走不通：
   *
   * <pre>
   * 0ms    起点 class = pI_x6G_sidebarCol
   * 701ms  已置为收起（我们改属性）  class 仍然 = pI_x6G_sidebarCol
   * 709ms  点了 DSH 的「打开侧边栏」
   * 912ms  body.data-dsh-rail-hidden = null   ← 只有 DSH 的按钮会动状态
   * 2060ms class 全程没有变过
   * </pre>
   *
   * 也就是说：**DSH 的状态权威是它自己那个切换按钮，不是我们的属性**。
   * 我们单方面改属性 → DSH 内部仍以为抽屉是开的 →
   * 用户再点开时，DSH 把它当成"关闭"，于是抽屉纹丝不动或又被缩回去
   * （这就是用户反复报的"回弹"）。
   *
   * 现在改成**委托**：请求什么状态，就去点 DSH 对应的那个按钮，
   * 让它自己把状态和动画走完；我们的属性只由下面那个 observer 跟随它。
   *
   * @param hidden true=收起, false=展开
   * @param fromUser 是否用户直接发起（用户发起时优先，不被自动同步压回）
   */
  function requestRail(hidden, fromUser) {
    /*
     * ★ 宽屏（真平板）**一律不接管**（2026-10-21）。
     *
     * 原因见上面那两条被限定在 data-dsh-mobile="1" 的 transform 规则：
     * 平板的侧边栏是栅格里的常驻列，我们这套"抽屉=位移"的状态机在那边没有任何意义，
     * 一旦被写进 data-dsh-rail-hidden，就会把内联侧边栏推出屏幕而列宽照样占着，
     * 聊天区被挤成窄缝、侧边栏还调不回来 —— 用户在平板上点一下会话就可能中招。
     */
    if (typeof window !== 'undefined' && !narrowNow()) {
      W.__dshRailSkippedWide = (W.__dshRailSkippedWide || 0) + 1;
      return false;
    }
    /*
     * 第七轮起**不再需要任何闩锁**：状态只有 DSH 一个来源，
     * 我们不再"压住"任何东西，也就没有需要防的中间态误判。
     * （railLatchUntil / railExplicitShowUntil 两个变量保留仅为兼容旧引用，
     *   代码里已不参与任何判断。）
     */

    /*
     * ★ 重入闸门（第六轮，最后一块拼图）。
     *
     * 下面会去 `b.click()` 点 DSH 的按钮 —— 而那一击**同样会经过我们自己的
     * click 监听器**（真机栈里看得很清楚：
     *   requestRail ← HTMLDocument.<anonymous> ← requestRail ← railPointerHandler）。
     * 于是"我们收一次 → 触发 DSH 切换 → 又被我们当成用户点击再收一次"，
     * 一个切换动作被做了两遍，抽屉就是收了又开／开了又收 —— 用户看到的"回弹"。
     *
     * ⚠️ 这里**不能**用一个"执行期间为真"的开关：我们的合成点击是**同步**派发的，
     * 而真实用户点击可能恰好排在同一段脚本里 —— 那样会把用户的点击也一起挡掉
     * （实测：用户点空白完全没反应，因为连"收起"都被自己的闸门吃了）。
     * 正确做法是**只在合成点击那一瞬间**放行/拦截，用时间戳标记，
     * 监听器看到"刚刚是我们自己合成的那一击"就跳过。
     */
    return requestRailInner(hidden, fromUser);
  }

  /**
   * 找 DSH 自己的抽屉切换按钮。
   *
   * <h3>为什么要单独抽出来、还要多路兜底</h3>
   * 0.3.9 里 `requestRail` 找不到按钮就"静默不做事"，结果用户装了之后
   * **侧边栏完全打不开** —— 一个查不到元素就让核心功能全废，不可接受。
   * 所以这里：三种选择器依次试，并返回"找到了哪个"供诊断。
   *
   * @param hidden true 表示想要"收起"，对应按钮标签是「收起侧边栏」
   */
  function findRailToggle(hidden) {
    var want = hidden ? '收起侧边栏' : '打开侧边栏';
    var sels = [
      '[class*="sidebarCol"] button[aria-label*="' + want + '"]',
      '[class*="logoRow"] button[aria-label*="侧边栏"]',
      'button[aria-label*="' + want + '"]'
    ];
    for (var i = 0; i < sels.length; i++) {
      try {
        var el = document.querySelector(sels[i]);
        if (el) return { btn: el, via: sels[i] };
      } catch (e) { }
    }
    /*
     * 最后兜底：任意一个"侧边栏"切换按钮，**按它的标签判断语义**。
     * 只有当它的语义与目标一致时才用（否则会把状态点反）。
     */
    try {
      var all = document.querySelectorAll('button[aria-label*="侧边栏"]');
      for (var j = 0; j < all.length; j++) {
        var lbl = all[j].getAttribute('aria-label') || '';
        if ((hidden && lbl.indexOf('收起') >= 0) || (!hidden && lbl.indexOf('打开') >= 0)) {
          return { btn: all[j], via: 'any+label(' + lbl + ')' };
        }
      }
    } catch (e2) { }
    return null;
  }

  function requestRailInner(hidden, fromUser) {
    /*
     * ★★★ 第八轮定稿（真机逐帧实测之后）：**真相就是我们这个属性**。
     *
     * 第七轮我按"只留 DSH 一套状态"改成委托点击 + 按按钮标签镜像，
     * 结果用户报"抽屉连开都开不了 / 开了关不掉"。用 tools/rail-who-moves.js
     * 逐帧量出了铁证：
     *
     *   我们设 attr=1          → tx = -280   抽屉真的收起 ✅
     *   我们清掉 attr          → tx = 0      抽屉真的展开 ✅
     *   点 DSH 自己的切换按钮  → tx 恒为 0   抽屉**一动不动**，只有按钮标签翻转 ❌
     *
     * 也就是说：**抽屉的位移已经完全由我们的 CSS（认 body[data-dsh-rail-hidden]）
     * 控制，DSH 的开合状态不再影响它**。所以第七轮那个"按按钮标签镜像"的前提是错的
     * —— 按钮标签跟画面根本不对应，照着它写属性必然把画面写反。
     *
     * 现在只有一份真相：`body[data-dsh-rail-hidden]`。
     *   · requestRail 直接写它（同步、立刻生效、可被工具单独验证）；
     *   · 写完**顺带**把 DSH 的按钮点一下，让它的标签跟上 ——
     *     这一步是"顺手对齐"，失败了也不影响画面（画面只认属性）。
     *     只有"标签与目标不一致"时才点，否则会把 DSH 状态翻反。
     */
    /*
     * 0.2.2（data-dsh-v22=1）：外壳换成了 dialog 版侧栏，
     * 开合完全由 DSH 自己的 data-sidebar-collapsed 控制，
     * 本补丁那套「fixed 抽屉 + transform 位移」已经按 v22 关掉了。
     * 所以这里只做一件事：点 DSH 顶部那个「打开/收起侧边栏」按钮。
     * （实测：这个按钮在 [data-shell-leading] 里；旧版那个藏在侧栏内部、0×0 的按钮点了没用。）
     */
    /*
     * 0.2.1-rc.x（data-dsh-v21=1）：侧栏还是**栅格里的常驻列**，DSH 自己只有
     * 「56px 图标轨 ⇄ 280px 展开」两态，没有抽屉。手机上我们要的是覆盖式抽屉，
     * 所以：位移由我们自己的 body[data-dsh-rail-hidden] 控制（CSS 里给它 fixed），
     * 内容展开交给 DSH 自己的按钮（不展开就只有一排图标，会话列表根本不渲染）。
     */
    if (document.documentElement.getAttribute('data-dsh-v21') === '1') {
      var wantHide21 = !!hidden;
      if (wantHide21) {
        document.body.setAttribute('data-dsh-rail-hidden', '1');
        railDiag('v21: 收起（属性）');
        return true;
      }
      var fr21 = document.querySelector('[data-dsh-frame]') || document.querySelector('[data-sidebar-collapsed]');
      var collapsed21 = !!(fr21 && fr21.hasAttribute('data-sidebar-collapsed'))
                     || !!document.querySelector('[class*="sidebarCol"] [class*="collapsed"]');
      var tog21 = document.querySelector('button[aria-label="打开侧边栏"]')
               || document.querySelector('button[aria-label="Open sidebar" i]')
               || document.querySelector('[data-shell-leading] button[aria-label*="侧边栏"], [data-shell-leading] button[aria-label*="sidebar" i]')
               || document.querySelector('[data-slot="sidebar"] button[aria-label*="侧边栏"], [data-slot="sidebar"] button[aria-label*="sidebar" i]')
               || document.querySelector('[class*="sidebarCol"] button[aria-label*="侧边栏"], [class*="sidebarCol"] button[aria-label*="sidebar" i]');
      railDiag('v21: 展开（DSH collapsed=' + collapsed21 + '，按钮=' + (tog21 ? '有' : '无') + '）');
      if (collapsed21 && tog21) {
        var prevD21 = railDelegating;
        railDelegating = true;
        try { tog21.click(); } finally { railDelegating = prevD21; }
      }
      /*
       * 等一帧再滑进来：DSH 展开是同步重排（渲染整份会话列表），
       * 立刻撤属性会在"内容还没长好"时开始滑动，看起来像滑进来一个空抽屉。
       */
      setTimeout(function () {
        try { document.body.removeAttribute('data-dsh-rail-hidden'); } catch (e) { }
      }, 60);
      return true;
    }

    if (document.documentElement.getAttribute('data-dsh-v22') === '1') {
      var fr22 = document.querySelector('[data-dsh-frame]') || document.querySelector('[data-sidebar-drawer]');
      var isCollapsed22 = !!(fr22 && fr22.hasAttribute('data-sidebar-collapsed'));
      var wantCollapse = !!hidden;
      if (wantCollapse) {
        if (isCollapsed22) return true;
        // DSH 0.3.0 展开抽屉时会给 [data-shell-leading] 加 inert="inert"，因此关闭优先点 [data-sidebar-mask]（永不 inert 且多语言无关）
        var closeBtn22 = document.querySelector('[data-sidebar-mask]')
                || document.querySelector('[data-slot="sidebar"] button[aria-label*="收起"]')
                || document.querySelector('[data-slot="sidebar"] button[aria-label*="Collapse" i]')
                || document.querySelector('[data-slot="sidebar"] button[aria-label*="Close" i]')
                || document.querySelector('button[aria-label="收起侧边栏"]');
        if (!closeBtn22) { railDiag('v22: 找不到抽屉关闭目标'); return false; }
        railDiag('v22: 关闭抽屉 -> ' + (closeBtn22.getAttribute('aria-label') || closeBtn22.getAttribute('data-sidebar-mask') || closeBtn22.tagName));
        var prevDc = railDelegating;
        railDelegating = true;
        try { closeBtn22.click(); } finally { railDelegating = prevDc; }
        return true;
      }
      if (!isCollapsed22 && fr22) return true;
      // 展开优先点 0.3.0 稳定属性 [data-sidebar-opener]（兼容中/英/日等所有界面语言）
      var lead = document.querySelector('[data-shell-leading] button[data-sidebar-opener]')
              || document.querySelector('button[data-sidebar-opener]')
              || document.querySelector('[data-shell-leading] button[aria-label*="侧边栏"]')
              || document.querySelector('[data-shell-leading] button[aria-label*="sidebar" i]')
              || document.querySelector('button[aria-label="打开侧边栏"]')
              || document.querySelector('button[aria-label="Open sidebar" i]')
              || document.querySelector('[data-slot="sidebar"] button[aria-label*="侧边栏"]');
      if (!lead) { railDiag('v22: 找不到侧栏打开按钮'); return false; }
      var lbl2 = lead.getAttribute('aria-label') || 'data-sidebar-opener';
      railDiag('v22: 打开抽屉 -> "' + lbl2 + '"');
      var prevD2 = railDelegating;
      railDelegating = true;
      try { lead.click(); } finally { railDelegating = prevD2; }
      return true;
    }

    var want = hidden ? '1' : '0';
    var cur = document.body.getAttribute('data-dsh-rail-hidden');
    if (cur === want) {
      railDiag('requestRail(' + (hidden ? 'hide' : 'show') + ') → 已是目标状态，无动作');
      return true;
    }

    /*
     * ★★★ 第九轮（2026-10-21）：**滑动和"DSH 重排内容"必须错开时间**。
     *
     * 【用户报的现象】"收回的时候感觉有两个抽屉一样，外层的先回去了，
     *   内层的才回去，而且动画帧数低。"
     *
     * 【逐帧实测（CDP 采的，别的都是猜）】
     *   t=63ms   我们写了属性，按理这一帧就该开始滑
     *   t=112ms  出现一个 49ms 的长帧        ← 同期 DSH 在做同步重渲染
     *   t=161ms  抽屉才真正开始动            ← 中间 100ms 白等
     *   t=277ms  collapsed 类翻转、内层开始重排（外层已经滑掉 90%）
     *   t=377ms  外层滑完
     * 也就是说：**我们点 DSH 按钮 → 它同步重渲染（阻塞主线程）→
     * 既拖慢了滑动的起手，又让内层内容在外层快滑完时才跟着变**。
     * 屏幕上就是"两个抽屉：外面的先回去，里面的后回去"。
     *
     * 【改法】把那次点击**挪出滑动窗口**：
     *   · 收起：先滑走（这一帧只有 transform，干净），滑完再让 DSH 缩成窄轨
     *     —— 那时它已经在屏幕外，怎么重排都看不见；
     *   · 展开：先在屏幕外把内容展开好，再滑进来 —— 否则会滑进来一个"空的窄抽屉"
     *     （这正是 0.4.1 那次线上事故：抽屉里只有一列图标）。
     */
    if (railFlipTimer) { clearTimeout(railFlipTimer); railFlipTimer = 0; }

    if (hidden) {
      // ① 唯一真相：先写属性 → 这一帧就开始滑
      document.body.setAttribute('data-dsh-rail-hidden', '1');
      railSettleAt = Date.now() + RAIL_FLIP_CLOSE_MS + RAIL_SETTLE_PAD_MS;
      railPerfStart(RAIL_FLIP_CLOSE_MS);
      railDiag('requestRail(hide) → 已写属性，开始滑动；DSH 同步延后 '
               + RAIL_FLIP_CLOSE_MS + 'ms');
      railFlipTimer = setTimeout(function () {
        railFlipTimer = 0;
        syncDshCollapsedNow(true);
      }, RAIL_FLIP_CLOSE_MS);
      return true;
    }

    /*
     * ② 展开：先保持隐藏（attr=1），让 DSH 在**屏幕外**把完整内容渲染好，再撤属性滑进来。
     */
    document.body.setAttribute('data-dsh-rail-hidden', '1');
    syncDshCollapsedNow(false);
    railSettleAt = Date.now() + RAIL_FLIP_OPEN_MS + 260 + RAIL_SETTLE_PAD_MS;
    railPerfStart(RAIL_FLIP_OPEN_MS + 260);
    railDiag('requestRail(show) → 先在屏幕外展开内容，' + RAIL_FLIP_OPEN_MS + 'ms 后滑入');
    railFlipTimer = setTimeout(function () {
      railFlipTimer = 0;
      document.body.removeAttribute('data-dsh-rail-hidden');
    }, RAIL_FLIP_OPEN_MS);
    return true;
  }

  /**
   * 让 DSH 自己也走到目标状态（它会重排内容：窄轨道 ↔ 完整抽屉）。
   *
   * <p>为什么必须做这一步：位移是我们 CSS 管的，但**内容由 DSH 渲染** ——
   * 它靠内部类名 {@code collapsed} 决定渲染窄轨道还是完整抽屉。
   * 只写我们的属性只会滑动，DSH 仍带 {@code collapsed}，于是滑出一个只有一列图标的
   * "大抽屉"（0.4.1 的线上事故，见下面的长注释）。
   *
   * <p>为什么抽成函数：时间和滑动**错开**由调用方决定（见上面 requestRailInner 的说明）。
   *
   * @param hidden true 表示希望 DSH 处于收起（collapsed）状态
   */
  function syncDshCollapsedNow(hidden) {
    /*
     * ★★★ ② 让 **DSH 也走到同一状态** —— 这一步不是"顺手对齐"，是**必须的**。
     *
     * 【本次线上报障的根因】用户点浮动鲸鱼，抽屉滑出来了，但**里面只有一列图标**
     * （会话列表没有，`treeitem` 数 = 0），看起来就是"大抽屉/空抽屉"。
     *
     * 原因：我们把抽屉的**位移**交给自己的 CSS（认 body[data-dsh-rail-hidden]），
     * 但**内容由 DSH 渲染** —— 它靠内部类名 `hHd-Xa_collapsed` 决定渲染"窄轨道"还是"完整抽屉"。
     * 只写我们的属性只会滑动，DSH 仍带 `collapsed`，于是渲染窄轨道。
     *
     * 逐帧实测（tools/rail-collapsed-probe.js）证据：
     *   起点(收起)   collapsed类=root collapsed quietBars   attr=1  会话项=0
     *   点DSH按钮+200ms  collapsed类=root quietBars          attr=   会话项=6  ← 内容出来了
     *
     * 所以必须点它自己的切换按钮，把 `collapsed` 摘掉/加回。
     *
     * ⚠️ 上一轮我删掉过这一步，因为"每次都把状态翻反"。真正的原因是：
     *   · 我用 `findRailToggle(!hidden)` 找按钮，语义正好相反；
     *   · 而且按钮标签与画面不同步，按标签判方向必然出错。
     * 现在改成**按当前类名判方向**：只有"DSH 的状态与目标不符"时才点，
     * 且找按钮时**不看标签**（那玩意不可靠），取 DOM 里那颗切换按钮即可。
     *
     * 用 railDelegating 包住这一击：它会再次进入我们自己的 click 监听器，
     * 不拦住就会翻两次（历史踩过）。点击是同步的，标志在事件循环内复位，
     * 真实用户事件不会被误伤。
     */
    try {
      /*
       * ⚠️ 选择器**必须限定在侧边栏内**（`[class*="sidebarCol"] ` 前缀）。
       *
       * 踩过的坑：原来写的是 `document.querySelector('[class*="hHd-Xa_root"]')`，
       * 而**我们注入的浮动鲸鱼按钮内部也带这个类**（复用了 DSH 侧边栏的图标 HTML）。
       * 冷启动时侧边栏还没渲染，于是选到了浮按钮里那个 —— 它**不含 collapsed**，
       * 于是读到 dshCollapsed=false → 判定"无需翻转" → **DSH 永远停在收起**，
       * 抽屉滑出来了但内容只有一列图标（用户看到的"大抽屉/空抽屉"）。
       *
       * 这个 bug 之所以难查：读错了元素却**不报错**，只是静默不动作。
       * 所以下面每一步都留痕，catch 里也留痕（不再吞异常）。
       */
      /*
       * 低版本内核兼容：不要写死单个 CSS Module 哈希（hHd-Xa_root 会在不同 0.1.x/0.2.0 构建里变化）。
       * 优先读 frame 上的 data-sidebar-collapsed，再兜底查 sidebarCol 里的 *collapsed* 类名。
       */
      var frameEl = document.querySelector('[data-dsh-frame]') || document.querySelector('[data-sidebar-collapsed]');
      var rootEl = document.querySelector('[class*="sidebarCol"] [class*="_root"]')
                || document.querySelector('[class*="sidebarCol"] > div');
      var dshCollapsed = !!(
        (frameEl && frameEl.hasAttribute('data-sidebar-collapsed'))
        || (rootEl && /collapsed/i.test(rootEl.className || ''))
        || document.querySelector('[class*="sidebarCol"] [class*="collapsed"]')
      );
      /* 我们要收起 → DSH 应当处于 collapsed；要展开 → 不应处于 collapsed */
      var needFlip = (hidden !== dshCollapsed);
      railDiag('  ↳ DSH同步检查: rootEl=' + (rootEl ? 'ok' : 'null')
               + ' dshCollapsed=' + dshCollapsed + ' 目标hidden=' + hidden
               + ' needFlip=' + needFlip);
      if (needFlip) {
        var tog = (rootEl && rootEl.querySelector('button[aria-label*="侧边栏"], button[aria-label*="sidebar" i]'))
               || document.querySelector('[data-shell-leading] button[aria-label*="侧边栏"], [data-shell-leading] button[aria-label*="sidebar" i]')
               || document.querySelector('[class*="sidebarCol"] button[aria-label*="侧边栏"], [class*="sidebarCol"] button[aria-label*="sidebar" i]')
               || document.querySelector('button[aria-label*="侧边栏"], button[aria-label*="sidebar" i]');
        railDiag('  ↳ 找到切换按钮: ' + (tog ? ((tog.getAttribute('aria-label') || tog.tagName)) : 'null'));
        if (tog) {
          var prevD = railDelegating;
          railDelegating = true;
          try { tog.click(); } finally { railDelegating = prevD; }
          railDiag('  ↳ 已同步 DSH 内容状态（' + (hidden ? '收起' : '展开') + '）');
        } else {
          railDiag('  ↳ 找不到 DSH 切换按钮，内容状态未同步');
        }
      } else {
        railDiag('  ↳ DSH 内容状态已一致，无需翻转');
      }
    } catch (e) {
      railDiag('  ↳ DSH同步异常: ' + (e && e.message ? e.message : e));
    }
  }

  /**
   * 收起抽屉。
   *
   * <p>⚠️ 2026-10-21 改为**直接走 requestRail**，不再去点 DSH 的「收起侧边栏」按钮。
   *
   * <p>以前点那个按钮是为了"让 DSH 自己把内容状态也切过去"。问题是它会**立刻**
   * 重排内容（React 同步渲染 50–100ms），而我们的滑动是 260ms —— 两条动画叠在一起，
   * 用户看到的就是"两个抽屉：外层先回、内层后回"。现在 requestRail 会先滑完
   * 再同步 DSH 的状态（那时抽屉已在屏幕外，重排看不见）。
   */
  function collapseRail() {
    return requestRail(true, false);
  }

  /**
   * 手机上的抽屉必须"选完就收"。
   *
   * DSH 是按**桌面常驻栏**设计的：点了「新建会话」或某条会话后，
   * 侧边栏本来就该一直在那儿，所以它自己不负责收起。
   * 但在手机上抽屉是覆盖整屏的，不收起来用户就"回不到对话页"——
   * 这正是用户反馈的"点击创建新对话无法自动弹回对话页，切换对话后同理"。
   *
   * 这里用事件委托（capture）盯着抽屉内部的点击：
   * 命中「新建会话」按钮或会话列表区域里的可点元素时，等 DSH 自己处理完再收起。
   */
  function patchDrawerAutoClose() {
    if (W.__dshDrawerAutoClose) return;
    W.__dshDrawerAutoClose = true;
    document.addEventListener('click', function (ev) {
      // 我们自己派发的那一击（requestRail 去点 DSH 按钮）—— 不算用户操作
      if (railDelegating) return;
      /*
       * 「选完就收」是**手机抽屉**才需要的（抽屉会盖住对话，不收就回不去）。
       * 平板的侧边栏是常驻的，DSH 自己就是"点了会话侧边栏还在"，
       * 这里必须放过去 —— 否则 collapseRail() 会在平板上去动抽屉状态，
       * 把内联侧边栏推出屏幕（2026-10-21 修）。
       */
      if (!narrowNow()) return;
      var t = ev.target;
      if (!t || !t.closest) return;
      /*
       * 我们自己正在编排抽屉（比如从插件页返回：要先切走再切回来），
       * 中间那几次会话切换**不能让抽屉自己收起** —— 否则用户看到的就是
       * "抽屉先回去、又弹回来、再跟对话一起收"，很乱。见 __dshHandleBack。
       */
      if (W.__dshHoldDrawer) return;

      /*
       * 说明：侧边栏切换按钮（打开/收起侧边栏）的接管**不在这里** ——
       * 因为 railTapHandler 里那条"抽屉里的点击直接 return"更早执行，
       * 写在这里永远不会被调用（踩过）。它现在位于 railTapHandler 内部、
       * 在那条 return **之前**，见那里的注释。
       */

      var side = t.closest('[class*="sidebarCol"], [data-slot="sidebar"]');
      if (!side) return;

      /*
       * 点「…」（rowActions 那一小块）只是开菜单，不等于"选完了会话"，
       * 抽屉要留着。DSH 自己的 onClick 里有 e.stopPropagation()，
       * 本来就不会顺带切换会话；但抽屉收不收是在**这里**判定的，
       * 不排除掉就会出现"点一下会话菜单，整个侧边栏没了"。
       */
      if (t.closest('[class*="sidebarCol"] [class*="rowActions"]')) return;

      /*
       * 判定"点的是会话条目"，用 role 而不是哈希类名：
       *  · 工作区节点：role="treeitem" + aria-expanded（点它是展开/折叠，抽屉要留着）
       *  · 会话条目：  role="treeitem" 且**没有** aria-expanded
       *    （实测 YDXeBa_sessionRow 带 aria-selected，projectRow 带 aria-expanded）
       * 之前用「在 _regionArea 里 + 有可点祖先」来猜，结果会话行是普通 div，
       * 猜不中 —— 点会话根本不会收起抽屉。
       */
      var row = t.closest('[role="treeitem"]');
      var isSessionRow = !!row && !row.hasAttribute('aria-expanded');
      /*
       * 会话行现在是"两次点击"（见 patchSessionRowTwoTap）：
       * 第一次点只亮出「…」，**并没有切换会话**，抽屉自然不该收。
       * 那次点击被打上了 __dshConsumed 标记。两个监听器都挂在 document 的
       * 捕获阶段，而 stopPropagation 拦不住**同一个节点**上的其它监听器，
       * 所以这里一定看得到它（patchSessionRowTwoTap 注册得更早，
       * 由 apply() 里的调用顺序保证，别调换）。
       */
      /*
       * 侧边栏的「插件」入口：点它会把中间栏切成插件页。抽屉不收的话会**盖住**
       * 插件页右上角的「添加插件」按钮（实测那个按钮在 x=236..331，
       * 正好压在 280px 宽的抽屉底下，看起来就像"按钮坏了"）。
       */
      var isPanelRow = !!t.closest('button[aria-label="插件"]');
      var isNewSession = !!t.closest('[class*="_newSession"], button[aria-label="新建会话"]');
      /*
       * 「添加工作区」会打开一个 portal 到 body 的选择框（实测 z-index 1000）。
       * 抽屉不收起来的话它有一大半压在抽屉底下，看着像"点了没反应"。
       * 用户明确要求这里要把抽屉收起来。
       */
      var isAddWorkspace = !!t.closest('button[aria-label="添加工作区"]');
      /*
       * 抽屉顶部那一排"点了就会把中间栏换成别的东西"的入口 —— 点了都该收起来，
       * 否则抽屉就盖在新页面上（插件页那次事故就是这么发现的：抽屉挡住了
       * 「添加插件」按钮）。
       *
       * ★ 2026-10-21 用户报「打开自动化任务后抽屉不会自动回去」：
       * 下面这张表原先只有「新建会话 / 插件 / 添加工作区」，漏了「自动化任务」。
       * 用 aria-label **精确匹配**（实测这几个按钮都带 aria-label，见 CDP 抓的
       * 抽屉按钮清单：新建会话 / 插件 / 自动化任务 / 添加工作区 / 搜索会话 / 账号菜单）。
       * 「账号菜单」故意不在表里 —— 它只弹一个菜单，页面没变，抽屉该留着。
       */
      var navLabels = ['自动化任务', '搜索会话'];
      var isNavRow = false;
      for (var ni = 0; ni < navLabels.length; ni++) {
        if (t.closest('button[aria-label="' + navLabels[ni] + '"]')) { isNavRow = true; break; }
      }
      if (!isSessionRow && !isNewSession && !isAddWorkspace && !isPanelRow && !isNavRow) return;

      /*
       * ★★★ 0.4.9.1（用户原话：「切换对话有卡顿感，停顿感来源于"等加载完再回"」）
       *
       * 这里原来是 `setTimeout(collapseRail, 80)` —— 先请 DSH 把切换做完，
       * 80ms 后再开始收抽屉。加上 DSH 那次同步重渲染的 50–100ms，
       * 用户手感就是"点了一下，先愣一会儿，然后才回"。
       *
       * 现在改成 **同一拍就收**：本监听器挂在捕获阶段，比 DSH 自己的 onClick 还早，
       * 于是这一帧就写属性、抽屉立刻开始滑（纯 transform，不等任何数据）；
       * DSH 随后在同一拍里切会话、渲染历史，那点阻塞正好落在抽屉滑走的过程中。
       * 用户要的就是这个顺序：**先回对话页，历史让 DSH 自己慢慢加载**。
       *
       * 唯一保留 80ms 延后的是「添加工作区」—— 它弹的是挂到 body 的浮层，
       * 跟抽屉滑出挤在同一帧会看到浮层"从抽屉里飞出来"。
       */
      if (isAddWorkspace) { setTimeout(collapseRail, 80); return; }
      railDiag('抽屉内点选（' + (isSessionRow ? '会话行' : isNewSession ? '新建会话'
              : isPanelRow ? '插件' : '导航项') + '）→ 立即收起');
      collapseRail();
    }, true);
  }

  /**
   * 抽屉打开时，点右边那块"对话区"也要能收起来 —— 用户要的是"点回去就回原会话"。
   *
   * <h3>为什么需要它</h3>
   * patchDrawerAutoClose 只认**抽屉内部**的点击（选会话/新建会话）。用户的手势是
   * "划出会话列表看一眼，然后直接点右边那块对话区想回去"，而那块区域点下去
   * 什么都不会发生，看起来就是"点了没反应、退不回原来的会话"。
   * 用户原话："调出会话列表后点击右侧会话区域无法回退至原会话"。
   *
   * <h3>为什么只认 centerCol</h3>
   * `[class*="centerCol"]` 是中间栏（对话正文），它是"右边那块"最稳的锚点：
   *   · 抽屉在 sidebarCol 里，点它不会命中 centerCol；
   *   · 鲸鱼按钮、右侧栏都在 centerCol 之外，所以不会被误伤；
   *   · 平板上 centerCol 常驻可见（没有抽屉这回事），所以本函数**只在窄屏 + 抽屉打开时**生效。
   *
   * <h3>⚠️ "抽屉开着"的判据（这里栽过一次，别再写反）</h3>
   * `body[data-dsh-rail-hidden]` = **抽屉已经收起**（名字就是"轨道被藏起来"）。
   * 第一版把它当成"抽屉开着"，于是 `if (!hasAttribute(...)) return;` 在正常情况下
   * 直接返回 —— 真机 CDP 实测点下去毫无反应，而代码看起来完全"合理"。
   *
   * <h3>为什么不能只看宽度</h3>
   * 真机实测（360dp 宽、抽屉 280dp）：抽屉**收起后 `sidebarCol` 的宽度仍然是 280** ——
   * 它是靠 `translateX(-280)` 移出屏幕的（点开后 `getBoundingClientRect().x` 从
   * -280 变 0）。所以"宽度 ≥ 200 就算开着"会把收起态误判成打开，
   * 于是点侧边栏反而把抽屉**拉开** —— 比不修还糟。
   * 现在改成：① 用户动作后的闩锁期用我们自己的状态；② 闩锁到期后用
   * `elementFromPoint` 直接看"抽屉原来占的那块位置"露出来的是谁 —— 这是几何事实，
   * 不依赖任何类名或宽度假设。
   *
   * <h3>为什么不用遮罩</h3>
   * 加一层半透明遮罩 + 点击关闭是最常见的写法，但这里行不通：抽屉下的内容
   * 仍然要能被 DSH 自己正常收到事件（比如点会话行切换），遮罩会把它们吃掉。
   * 事件委托不改 DOM 结构，风险最小 —— 宁可少改，也不要加不可靠的判断逻辑。
   */
  function drawerOpen() {
    if (document.documentElement.getAttribute('data-dsh-v22real') === '1') {
      var frReal = document.querySelector('[data-sidebar-drawer]') || document.querySelector('[data-dsh-frame]');
      return !!(frReal && !frReal.hasAttribute('data-sidebar-collapsed'));
    }
    var side = document.querySelector('[class*="sidebarCol"], [data-slot="sidebar"]');
    if (!side) return false;
    return document.body.getAttribute('data-dsh-rail-hidden') !== '1';
  }

  function patchWindowTapToCloseRail() {
    if (W.__dshTapCloseRail) return;
    W.__dshTapCloseRail = true;

    /*
     * ★ 点击取证日志（`window.__dshClickLog`）。
     *
     * 用户反馈"点侧边栏的关闭按钮关不掉"。我无法看到他的屏幕，
     * 而他点的到底是哪个元素（DSH 的切换按钮？注入的鲸鱼按钮？某个插件按钮？）
     * 直接决定该改哪里。之前只能靠猜，代价是改了五轮都没中。
     *
     * 所以这里把所有点击记下来（最多 30 条）：点到了谁、坐标、当时抽屉是开是关、
     * 以及那一击有没有被当作"收抽屉"处理。出问题时报一条命令就能看现场：
     *   node tools/cdp.mjs --file tools/rail-clicklog.js
     */
    if (!W.__dshClickLog) {
      W.__dshClickLog = [];
      W.addEventListener('click', function (ev) {
        try {
          var t = ev.target;
          var el = t && t.closest ? (t.closest('button,[role="button"],a') || t) : t;
          var lbl = el && el.getAttribute ? (el.getAttribute('aria-label') || '') : '';
          W.__dshClickLog.push({
            t: Date.now() % 1000000,
            tag: el ? el.tagName : '',
            id: el ? (el.id || '') : '',
            cls: el ? (el.className || '').toString().slice(0, 34) : '',
            aria: lbl.slice(0, 24),
            x: Math.round(ev.clientX), y: Math.round(ev.clientY),
            inSide: !!(t && t.closest && t.closest('[class*="sidebarCol"]')),
            railHidden: document.body.getAttribute('data-dsh-rail-hidden') === '1',
          });
          if (W.__dshClickLog.length > 30) W.__dshClickLog.shift();
        } catch (e) { }
      }, true);
    }
    /**
     * 「刚刚点过抽屉切换按钮」的冷却时间。
     *
     * 起因（真机时间线实测）：我们收起抽屉是**直接改 body 属性**，
     * 而 DSH 的按钮状态是它自己那边维护的 —— 两者的内部状态**不会自动对齐**。
     * 于是"收起后马上再点开"时，DSH 仍以为抽屉是开的，
     * 那一下点击被它当成"关闭"处理，用户看到的就是"点了不弹出来 / 回弹"。
     *
     * 这个冷却只做一件事：**极短时间内不重复转发**同一次连点，
     * 避免和 DSH 正在跑的过渡打架。真正的状态权威仍然交给 DSH 自己。
     */
    var railToggleCooldownUntil = 0;

    /**
     * 最近一次"收起抽屉"动作的时间戳 —— 用来给 click 与 pointerup 去重。
     *
     * 同一次触摸会先来 pointerup、再来 click（或反之，取决于浏览器是否把 click 抑制掉），
     * 两个监听器都会尝试收一次；不去重就会收两次，
     * 加上"收起"会委托点击 DSH 的按钮（这是个**切换**），第二次就把抽屉又打开了
     * —— 现象正是用户反复报的"回弹"。
     */
    var railLastTapAt = 0;

  /**
   * 「我们正在派发自己合成的点击」标志 —— **只在 `b.click()` 那一瞬为真**。
   *
   * <h3>为什么必须是同步的一瞬，而不是一段时间窗口</h3>
   * requestRail 会去点 DSH 的按钮，而那一击**会再次进入我们自己的 click 监听器**
   * （带调用栈的 __dshRailDiag 抓到的环：
   *   requestRailInner → 点按钮 → HTMLDocument 监听器 → requestRailInner → …）。
   * 不拦住就会把一次切换做成两次，用户感受就是**点按钮关不掉抽屉**。
   *
   * 但拦的窗口**不能是一段时间**（时间戳版本踩过：紧随其后的真实 pointerup
   * 落进 60ms 窗口被忽略，点空白完全没反应）。我们的合成点击是**同步派发**的，
   * 所以只要在 `click()` 前后置位/清位即可 —— 真实事件都在之后的事件循环里，
   * 那时标志早已复位，绝不会被误伤。
   */

  /**
   * 「这个点击事件已经处理过」—— 用**事件对象引用**去重。
   *
   * 见 railTapHandler 的说明：handler 同时挂在 window 与 document 捕获阶段，
   * 一次点击会进来两次，两次判定基准不同会互相抵消。
   *
   * 为什么不用 ev.timeStamp：合成点击会复用同一个时间戳，
   * 导致后续点击被误判成"已处理"而完全失效（实测踩到）。
   * 同一次派发传给两个监听器的是同一个事件对象 —— 引用比对才可靠。
   */
  var railHandledEv = null;
    /*
     * ★ 为什么在 window 和 document 上**都挂**（且都用捕获阶段）：
     *
     * window 的捕获阶段是整条传播链的**最外层、最先执行**的位置。
     * 真机实测（tools/rail-diagnose.js 的探针）：抽屉右侧那块经常盖着
     * 卡片里的按钮（例如提示卡上的主按钮），按钮自己的处理里调了 stopPropagation ——
     * 于是事件**冒泡不到 document**，我们挂在 document 上的监听器收不到，
     * 表现就是"点空白回不去 / 点了没反应"。
     * 挂到 window 捕获阶段就不受它影响（我们最先跑）。
     *
     * 同一次点击会被这两个监听器各调用一次，但 handler 是幂等的：
     * 第一次就已把抽屉收起并 stopImmediatePropagation，
     * 第二次进来时 drawerOpen() 已经为假，直接返回。
     */
    function railTapHandler(ev) {
      // 我们自己派发的那一击（requestRail 去点 DSH 按钮产生的）—— 不能再当用户点击处理
      if (railDelegating) return;
      /*
       * ★★★ 去重：同一次派发只处理一次。
       *
       * 这是"关不掉"的**真正根因之一**（找了很久）：
       * 这个 handler 同时挂在 `window` 和 `document` 的捕获阶段，
       * 于是**一次点击会进来两次**。两次都会重新算 `wantHide = drawerOpen()` ——
       * 第一次算"收起"并执行，第二次基于**变化后**的状态算成"展开"，正好抵消。
       *
       * ⚠️ 不能用 `ev.timeStamp` 当指纹：实测合成点击（el.click()）会**复用同一个
       * 时间戳**，于是第 2 次起的点击全被误判成"已处理"，处理器再也不跑
       * （现象：点一次有效，之后完全没反应，railDiag 也不再增长）。
       * 改用**引用比对**：同一次派发传给两个监听器的是**同一个事件对象**，
       * 引用相同即同一次；不同点击的事件对象必然不同。
       */
      if (ev === railHandledEv) return;
      railHandledEv = ev;
      // 编排抽屉期间（插件页返回那条路）不许收 —— 否则一开一合太乱
      if (W.__dshHoldDrawer) return;
      if (!narrowNow()) return;   // 平板没有抽屉
      var t = ev.target;
      if (!t || !t.closest) return;
      /*
       * 鲸鱼按钮自己是开关，**不能**再被点空白处收抽屉的逻辑吃掉：
       * 这个 handler 在捕获阶段先跑，否则会先收一次、再被按钮的 click 打开一次，
       * 用户看到的就是点了没反应（0.2.2 真机复现）。
       */
      if (t.closest('#dsh-rail-btn')) return;

      /*
       * ★★★ 第一优先：侧边栏切换按钮的接管。
       *
       * 这里**必须在下面那条 `if (!drawerOpen()) return;` 之前** ——
       * 那条守卫是给"点空白收起"用的（"抽屉本来就是收起的，没什么可收"），
       * 但它会把**抽屉收起时点切换按钮**也一并挡掉，于是永远打不开。
       * 实测（tools/rail-guard-trace.js）逐条复刻守卫链才定位到：
       *   drawerOpen=False → 直接 return，接管代码根本没机会执行。
       * 这个顺序错误我先后踩了两次（另一次是把它写在 patchDrawerAutoClose 里），
       * 所以现在把它放在**所有守卫之后的第一件事**。
       *
       * 为什么必须接管：取证日志（window.__dshClickLog）显示用户点的"关闭按钮"是
       *   BUTTON.hHd-Xa_iconButton.hHd-Xa_toggle
       * 它被我们自己的 CSS 弄成 [0,0,0,0]（收起时）或 28x28（展开时），
       * 而且 **DSH 的状态不驱动画面**（逐帧实测点它 20 次 tx 都是 0）——
       * 点它什么都不会发生，这就是"打不开 / 关不掉"。
       */
      var railToggle = t.closest('[class*="sidebarCol"] button[aria-label*="侧边栏"], [class*="sidebarCol"] button[aria-label*="sidebar" i], [data-slot="sidebar"] button[aria-label*="侧边栏"], [data-slot="sidebar"] button[aria-label*="sidebar" i]');
      if (railToggle) {
        /*
         * ★ 仅真 0.2.2+（data-dsh-v22real=1）放行 DSH 自己的原生抽屉切换；
         * 0.1.x / 0.2.0 / 0.2.1-rc.x（v21=1 或旧外壳）由本补丁接管收起，
         * 否则点侧栏里的「收起侧边栏」会把 DSH 内容缩成窄轨却不写 data-dsh-rail-hidden="1"，
         * 导致 280px 抽屉死锁在屏幕上关不掉。
         */
        if (document.documentElement.getAttribute('data-dsh-v22real') === '1') return;
        var rl = railToggle.getAttribute('aria-label') || '';
        var wantHide = drawerOpen();
        railDiag('侧边栏切换按钮被点: aria=' + rl + ' → ' + (wantHide ? '收起' : '展开'));
        requestRail(wantHide, true);
        ev.stopImmediatePropagation();
        ev.stopPropagation();
        return;
      }

      // 以下是"点空白收起"的路径：抽屉本来就是收起的话没什么可收
      if (!drawerOpen()) return;
      if (document.documentElement.getAttribute('data-dsh-v22real') === '1') return;

      /*
       * 说明：侧边栏切换按钮的接管已经**提到所有守卫之前**（见本函数上方），
       * 那里是有注释说明的正式位置。这里保持"其余抽屉内点击交给
       * patchDrawerAutoClose 判"的原逻辑即可。
       */

      // 抽屉里的其它点击交给 patchDrawerAutoClose 判（它有"点会话行才收"的细分规则）
      if (t.closest('[class*="sidebarCol"], [data-slot="sidebar"]')) return;
      // 兜底：从抽屉里长按/拖出去的浮层也不该被动到
      if (t.closest('[role="dialog"]')) return;

      var side = (document.documentElement.getAttribute('data-dsh-v21') === '1'
                  ? document.querySelector('[data-slot="sidebar"] > *')
                  : null)
              || document.querySelector('[class*="sidebarCol"]');
      if (!side) return;
      var sr = side.getBoundingClientRect();
      /*
       * 用"坐标"判定，但**两个层次都试**：
       *
       *   ① 真实触摸：ev.clientX/Y 是准的 → 直接按"在侧边栏右边缘之右"判；
       *   ② 合成事件/工具注入：有些途径（例如 CDP 的 Input.dispatchTouchEvent
       *      之外的手工构造）会给出 0,0 坐标，此时**退回 DOM 判据**
       *      （祖先链里有 centerCol 就算点在对话区）。
       *
       * 为什么要留 ②：真机排查时我一度用 0,0 的合成点击做验证，
       * 结果因为坐标是 0 而被坐标判据排除，误判成"监听器没挂上"，
       * 白查了一轮。两个层次都判之后，任何注入方式都能得到一致结果。
       */
      var byCoord = (ev.clientX > sr.right + 2)
                 && ev.clientY >= 0 && ev.clientY <= window.innerHeight
                 && ev.clientX >= 0 && ev.clientX <= window.innerWidth;
      var byDom = false;
      if (!byCoord && ev.clientX === 0 && ev.clientY === 0) {
        byDom = !!(t.closest('[class*="centerCol"]'));
      }
      if (!byCoord && !byDom) return;      // 落在抽屉里（或边界上）→ 不碰

      /*
       * 【为什么必须 stopPropagation —— 用户报的"侧边栏莫名弹回来"】
       *
       * 这段监听器挂在**捕获阶段**（第三个参数 true），比 DSH 自己的 click 处理**先**跑。
       * 第一版只调了 requestRail(true) 就放事件继续往下传，于是 DSH 的处理器随后跑，
       * 它看到"抽屉此刻是收起的"就把这次点击当成"切换抽屉" → **又把它打开**。
       * 用户看到的现象就是：点右侧空白处想回对话，结果侧边栏弹出来。
       *
       * 修法：这次点击的语义已经被我们消费掉（"点空白处 = 收抽屉"），
       * 就别再让它进入 DSH 的处理链。stopImmediatePropagation 连同一元素上
       * 其它监听器一起挡住。
       *
       * 注意**不用 preventDefault** —— 收抽屉不该改变 DSH 对这次点击的默认行为
       * （输入框失焦、取消文本选择这些），阻止它反而会出现"点了没反应"。
       */
      /*
       * 收起抽屉 —— 交给 requestRail，它现在会去点 DSH 自己的按钮，
       * 让"状态权威"只有 DSH 一个（见 requestRail 的第四轮说明）。
       * 这里**不要**再自己改属性或再点一次按钮，否则会点两次把状态翻过去。
       */
      if (Date.now() - railLastTapAt < 450) {
        // 同一次触摸的 pointerup 已经收过了 —— 再来一次会把抽屉又切换回来
        ev.stopImmediatePropagation();
        ev.stopPropagation();
        return;
      }
      railLastTapAt = Date.now();
      requestRail(true, true);
      ev.stopImmediatePropagation();
      ev.stopPropagation();
    }

    /*
     * ★ pointerup 兜底：真机实测发现，抽屉右侧那块如果落在一个**按钮**上
     * （探针里是卡片内的 `BUTTON.uV2eYG_primary`），那次触摸**根本不产生 click** ——
     * 按钮的处理把 click 抑制掉了。于是挂在 click 上的监听器（无论冒泡还是捕获）
     * 都收不到，用户感受就是"点了没反应"。
     *
     * pointerup 不会被这样抑制，用它兜底最稳。
     *
     * ⚠️ 但 pointerup 与 click 是**同一次触摸的两个事件**，必须防止同一次被处理两遍：
     * 真机诊断（带调用栈的 __dshRailDiag）抓到过这样的序列 ——
     * click 先把抽屉收起，紧接着同一次触摸的 pointerup 又来一次，
     * 于是"收起→又收起"或"展开→又被收起"，看上去就是回弹。
     * 下面用 railLastTapAt 做去重：一次触摸只认第一个到达的事件。
     */
    function railPointerHandler(ev) {
      if (railDelegating) return;                     // 我们自己派发的那一击
      if (W.__dshHoldDrawer) return;
      if (!narrowNow()) return;
      if (Date.now() - railLastTapAt < 450) return;   // 同一次触摸的另一个事件，忽略
      if (!drawerOpen()) return;
      if (document.documentElement.getAttribute('data-dsh-v22real') === '1') return;
      var t2 = ev.target;
      if (t2 && t2.closest && t2.closest('[class*="sidebarCol"], [data-slot="sidebar"]')) return;
      if (t2 && t2.closest && t2.closest('[role="dialog"]')) return;
      var s2 = (document.documentElement.getAttribute('data-dsh-v21') === '1'
                ? document.querySelector('[data-slot="sidebar"] > *')
                : null)
            || document.querySelector('[class*="sidebarCol"]');
      if (!s2) return;
      if (ev.clientX <= s2.getBoundingClientRect().right + 2) return;
      if (ev.clientY < 0 || ev.clientY > window.innerHeight) return;
      railLastTapAt = Date.now();
      requestRail(true, true);
    }

    // window 捕获（最先执行，扛得住内层 stopPropagation）+ document 捕获（兜底）
    W.addEventListener('click', railTapHandler, true);
    document.addEventListener('click', railTapHandler, true);
    W.addEventListener('pointerup', railPointerHandler, true);
  }

  /*
   * 【为什么不给会话行做"长按出菜单"】
   *
   * 试过两种写法（touchstart+定时器、pointerdown/up 计时），都不行，
   * 根因不在我们这边：**DSH 的 Menu 组件带 `closeOnPointerLeave: true`**。
   * 手机上一抬手就会派发 pointerleave，于是菜单刚被点开就立刻关掉 ——
   * 长按这条路在触屏上根本立不住。
   *
   * 所以改成"**「…」常显**"：CSS 里让会话行右侧的「…」一直可见（见上面那段），
   * 点它开菜单、点行本身切会话，两者互不干扰。
   * 这也顺手修掉了用户反馈的"连点两下弹出重命名"—— 那正是之前"两次点击"方案的副作用。
   */
  function patchQuestionCard() {
    var skip = null;
    var btns = document.querySelectorAll('button');
    for (var i = 0; i < btns.length; i++) {
      if ((btns[i].textContent || '').indexOf('跳过本题') >= 0) { skip = btns[i]; break; }
    }
    if (!skip) return;
    var actions = skip.parentElement;
    if (actions) actions.setAttribute('data-dsh-qactions', '1');
    var footer = actions ? actions.closest('footer') : null;
    if (footer) footer.setAttribute('data-dsh-qfooter', '1');
    var card = footer ? footer.parentElement : null;
    var frame = card ? card.parentElement : null;
    if (frame) frame.setAttribute('data-dsh-qframe', '1');
  }

  /**
   * 工作区选择器的"添加工作区"对话框：DSH 原生只列出容器里的「主目录」(/root)，
   * 而 /root 是空的，手机存储必须手输路径才能到 —— 用户根本找不到。
   * 这里在标题下方插入一排快捷入口，点一下直接跳到手机上的常用目录。
   */
  function patchWorkspacePicker() {
    var title = null;
    var all = document.querySelectorAll('div,span,h1,h2,h3,p');
    for (var i = 0; i < all.length; i++) {
      if (all[i].children.length === 0 && (all[i].textContent || '').trim() === '选择工作区目录') {
        title = all[i];
        break;
      }
    }
    if (!title) return;
    /*
     * 找准插入点：往上找第一个 display:flex + flex-direction:column 的祖先，
     * 那才是对话框的 header。
     *
     * ⚠️ 不能简单地用 title.parentElement —— 实测它常是 display:contents，
     * 在它后面插入会让快捷入口变成某个 flex 容器的子项，
     * 结果被丢到 x=336、高度撑满整屏（DOM 里有、屏幕上完全看不见）。
     */
    var header = null;
    var n = title;
    for (var j = 0; j < 8 && n && n !== document.body; j++) {
      var st = getComputedStyle(n);
      if (st.display === 'flex' && st.flexDirection === 'column') { header = n; break; }
      n = n.parentElement;
    }
    if (!header) return;
    if (header.querySelector('[data-dsh-shortcuts]')) return;

    var box = document.createElement('div');
    box.setAttribute('data-dsh-shortcuts', '1');
    var items = [
      ['📱 手机存储', '/sdcard'],
      ['📂 dsh 工作区', '/sdcard/dsh'],
      ['⬇️ 下载', '/sdcard/Download'],
      ['🖼 相册', '/sdcard/DCIM'],
      ['📷 图片', '/sdcard/Pictures'],
      ['📄 文档', '/sdcard/Documents'],
    ];
    for (var k = 0; k < items.length; k++) {
      (function (item) {
        var chip = document.createElement('button');
        chip.type = 'button';
        chip.textContent = item[0];
        chip.addEventListener('click', function (ev) {
          ev.preventDefault();
          ev.stopPropagation();
          renderDirMenu(item[1]);     // 进入可下钻的目录菜单，而不是直接选定
        }, true);
        box.appendChild(chip);
      })(items[k]);
    }
    // 插到标题之后（header 的第一个子元素通常就是标题行）
    var second = header.children.length > 0 ? header.children[0].nextSibling : null;
    header.insertBefore(box, second);
  }

  /** 找到选择器对话框的 header 容器（display:flex + column）。 */
  function pickerHeader() {
    var title = null;
    var all = document.querySelectorAll('div,span,h1,h2,h3,p');
    for (var i = 0; i < all.length; i++) {
      if (all[i].children.length === 0 && (all[i].textContent || '').trim() === '选择工作区目录') {
        title = all[i];
        break;
      }
    }
    if (!title) return null;
    var n = title;
    for (var j = 0; j < 8 && n && n !== document.body; j++) {
      var st = getComputedStyle(n);
      if (st.display === 'flex' && st.flexDirection === 'column') return n;
      n = n.parentElement;
    }
    return null;
  }

  /**
   * 渲染「可下钻的目录选择菜单」。
   *
   * 目录列表通过 JS 桥 DshAndroid.listDirs() 从 App 侧获取 ——
   * WebView 里的 JS 本身无法枚举设备文件系统。
   */
  function renderDirMenu(path) {
    var header = pickerHeader();
    if (!header) return;
    var old = document.querySelector('[data-dsh-dirmenu]');
    if (old) old.remove();

    var panel = document.createElement('div');
    panel.setAttribute('data-dsh-dirmenu', '1');

    var p = document.createElement('div');
    p.className = 'dsh-dm-path';
    p.textContent = path;
    panel.appendChild(p);

    var bar = document.createElement('div');
    bar.className = 'dsh-dm-bar';

    var up = document.createElement('button');
    up.type = 'button';
    up.textContent = '↑ 上级';
    up.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var parent = path.replace(/\/[^/]+\/?$/, '');
      renderDirMenu(parent === '' ? '/' : parent);
    }, true);
    bar.appendChild(up);

    var pick = document.createElement('button');
    pick.type = 'button';
    pick.className = 'dsh-dm-pick';
    pick.textContent = '✓ 选择此目录';
    pick.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      choosePath(path);            // 走 DSH 原生流程提交
    }, true);
    bar.appendChild(pick);
    panel.appendChild(bar);

    var list = document.createElement('div');
    list.className = 'dsh-dm-list';
    var dirs = [];
    try {
      if (window.DshAndroid && window.DshAndroid.listDirs) {
        dirs = JSON.parse(window.DshAndroid.listDirs(path)) || [];
      }
    } catch (e) {
      dirs = [];
    }
    if (!dirs.length) {
      var empty = document.createElement('div');
      empty.className = 'dsh-dm-empty';
      empty.textContent = '(此目录下没有子文件夹)';
      list.appendChild(empty);
    } else {
      for (var i = 0; i < dirs.length; i++) {
        (function (d) {
          var b = document.createElement('button');
          b.type = 'button';
          b.textContent = '📁 ' + d.n;
          b.addEventListener('click', function (ev) {
            ev.preventDefault();
            ev.stopPropagation();
            renderDirMenu(d.p);
          }, true);
          list.appendChild(b);
        })(dirs[i]);
      }
    }
    panel.appendChild(list);
    header.insertBefore(panel, header.children[1] || null);
  }

  /** 驱动 DSH 原生的"编辑路径 → 回车 → 打开"流程，跳到指定目录。 */
  function choosePath(path) {
    rememberPickedFolder(path);      // 侧边栏工作区名要用它
    var edit = document.querySelector('button[aria-label="编辑路径"]');
    if (edit) edit.click();
    var tries = 0;
    (function waitInput() {
      tries++;
      /*
       * ⚠️ 必须排除 type=file —— 页面里第一个 input 往往是附件选择器，
       * 而浏览器禁止脚本给文件输入框赋非空值，会抛
       *   InvalidStateError: This input element accepts a filename...
       */
      var inp = document.querySelector('input[type="text"], input:not([type="file"])');
      if (!inp) {
        if (tries < 15) setTimeout(waitInput, 200);
        return;
      }
      inp.focus();
      try {
        var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
        setter.call(inp, path);
        inp.dispatchEvent(new Event('input', { bubbles: true }));
      } catch (e) {
        inp.value = path;
        inp.dispatchEvent(new Event('input', { bubbles: true }));
      }
      setTimeout(function () {
        ['keydown', 'keyup'].forEach(function (t) {
          inp.dispatchEvent(new KeyboardEvent(t, {
            key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true,
          }));
        });
        setTimeout(function () {
          var bs = document.querySelectorAll('button');
          for (var i = 0; i < bs.length; i++) {
            if ((bs[i].textContent || '').trim() === '打开') { bs[i].click(); return; }
          }
        }, 800);
      }, 300);
    })();
  }

  /**
   * 判断当前是不是"落地页"（还没选工作区的新对话页）。
   *
   * 用途：右侧边栏那个开关只在真正干活时才出现 ——
   * 落地页把它打开里面什么文件都没有，留着纯占地方（用户要求 UI 整洁）。
   * 判据是输入框上方那个工作区按钮的文字：落地页显示「选择工作区」，
   * 选了工作区之后会变成工作区名字（例如「dsh」）。
   */
  function markLanding() {
    if (!document.body) return;
    var bs = document.querySelectorAll('button');
    var landing = false;
    for (var i = 0; i < bs.length; i++) {
      if ((bs[i].textContent || '').trim() === '选择工作区') { landing = true; break; }
    }
    if (landing) document.body.setAttribute('data-dsh-landing', '1');
    else document.body.removeAttribute('data-dsh-landing');
  }

  /**
   * 回车 = 换行，不再直接发送（用户明确要求）。
   *
   * DSH 沿用桌面语义："Enter 发送、Shift+Enter 换行"。可**手机上根本没有 Shift 键**，
   * 于是想多写两行的人一定会在第一个回车处被提前发出去。
   * 改成：**回车换行，发送只靠右下角那个发送按钮**。
   *
   * 做法：在 document 的**捕获阶段**拦下 Enter —— React 17+ 把事件委托挂在根容器上，
   * 而根容器是 document 的后代，所以捕获阶段一定比它早。
   * preventDefault + stopImmediatePropagation 让 DSH 完全收不到这次回车，
   * 再自己插入换行，行为不依赖 DSH 内部实现。
   *
   * 带修饰键的（Shift/Ctrl/Cmd/Alt + Enter）一律放行，不做干扰。
   */
  function patchComposerEnter() {
    if (W.__dshEnterPatch) return;
    W.__dshEnterPatch = true;
    document.addEventListener('keydown', function (ev) {
      if (ev.key !== 'Enter' && ev.keyCode !== 13) return;
      if (ev.shiftKey || ev.ctrlKey || ev.metaKey || ev.altKey) return;
      var t = ev.target;
      if (!t || !t.closest) return;
      if (!t.closest('[contenteditable="true"]')) return;

      ev.preventDefault();
      ev.stopImmediatePropagation();

      /*
       * ⚠️ 千万不要自己插换行。
       *
       * 这个输入框是 **Lexical** 编辑器（DOM 里有 `data-lexical-text`）。
       * 实测 `document.execCommand('insertLineBreak')` 会绕过 Lexical 的内部模型：
       * 它把已有内容整个替换成一个文本节点 "\n"（"AAA" 直接没了），
       * 而且 HTML 会把纯空白折叠掉 —— 输入框高度纹丝不动，**视觉上根本没换行**。
       *
       * 正确做法：把这次回车**改写成带 shiftKey 的 keydown 再派发一次**，
       * 让 Lexical 走它自己那条「Shift+Enter = 软换行」的命令路径。
       * 实测产物与 DSH 原生 Shift+Enter **完全一致**：
       *   <p><span>AAA</span><br><br data-lexical-managed-linebreak="true"></p>
       *   innerText "AAA\n\n"、输入框高度 36 → 52（真的多了一行）
       *
       * 合成事件带 shiftKey=true，会被上面那行修饰键判断直接放行，不会递归。
       */
      var target = ev.target || document.activeElement;
      if (target && target.dispatchEvent) {
        target.dispatchEvent(new KeyboardEvent('keydown', {
          key: 'Enter', code: 'Enter', keyCode: 13, which: 13,
          shiftKey: true, bubbles: true, cancelable: true, composed: true,
        }));
      }
    }, true);
  }

  /**
   * 把 DSH 的「在默认程序中打开 / 打开方式」改成走**安卓**。
   *
   * 【问题】这两个动作是**服务端**行为：网页 POST `/open-in-app/open`，
   * 由运行 dsh 的那台主机去拉起桌面程序。手机上主机就是 proot 容器，
   * 里面没有桌面环境，于是必然失败 —— 用户看到的是
   * 「此主机没有可用的桌面，无法打开文件或文件夹」。
   * （实测现场：聊天里文件卡片右下角的「打开方式」，以及正文里的
   *   `/sdcard/...` 文件引用，aria-label 都是"在默认程序中打开 …"。）
   *
   * 【做法】拦 `window.fetch`，命中那次 POST 就改调 App 的 JS 桥
   * `DshAndroid.openPath(path)`（App 那边换成 content:// 再弹系统的
   * 「选择打开方式」），并**伪造一个 200 响应**，免得 UI 弹出 open failed。
   *
   * 【为什么拦 fetch 而不是拦按钮】按钮有三处（文件卡片、正文引用、
   * 预览面板工具栏），类名还是 CSS Module 的哈希；而服务端调用只有这一个端点。
   * 拦端点既少又稳，DSH 以后加新入口也自动覆盖。
   */
  function patchOpenInApp() {
    if (W.__dshOpenInApp) return;
    if (typeof W.fetch !== 'function') return;
    W.__dshOpenInApp = true;
    var orig = W.fetch;
    W.fetch = function (input, init) {
      try {
        var url = typeof input === 'string' ? input
                : (input && input.url) ? input.url : '';
        if (url.indexOf('/open-in-app/open') >= 0
            && init && init.method === 'POST' && init.body
            && W.DshAndroid && W.DshAndroid.openPath) {
          var body = JSON.parse(init.body);
          var path = body && body.path;
          if (path) {
            W.DshAndroid.openPath(String(path));
            // 同一个 URL 的调用方只检查 response.ok，给个空 JSON 就够
            return Promise.resolve(new Response('{}', {
              status: 200,
              headers: { 'content-type': 'application/json' },
            }));
          }
        }
      } catch (e) {
        // 解析失败就走原路，绝不因为我们的拦截把页面搞坏
      }
      return orig.apply(this, arguments);
    };

    /*
     * 光拦 fetch 还不够 —— 实测点了没反应。
     *
     * 因为 DSH 的交互是两步：先 GET /open-in-app/apps 拿"可用的桌面程序"列表，
     * 用户从菜单里选一个，才会 POST /open-in-app/open。
     * 而手机上那个列表**是空的**（没有 VS Code 之类的桌面程序），
     * 于是菜单里一个选项都没有，点击根本不走到 launch()，fetch 也就没机会被拦。
     *
     * 所以在**点击**这一层就接管：识别那两类按钮，直接取路径交给 App。
     *   ① 正文里的文件引用：aria-label = "在默认程序中打开 <路径>"
     *   ② 预览面板工具栏的「打开方式」：路径在面板头部（[class*="_path"][title]）
     */
    document.addEventListener('click', function (ev) {
      var t = ev.target;
      if (!t || !t.closest) return;
      var path = null;

      var chip = t.closest('button[aria-label^="在默认程序中打开 "]');
      if (chip) {
        path = chip.getAttribute('title')
            || (chip.getAttribute('aria-label') || '').replace('在默认程序中打开 ', '');
      }
      if (!path) {
        var tool = t.closest('[data-sidebar-right-panel] button[aria-label="打开方式"]');
        if (tool) {
          var p = document.querySelector('[data-sidebar-right-panel] [class*="_path"][title]');
          if (p) path = p.getAttribute('title');
        }
      }
      if (!path) return;
      if (!(W.DshAndroid && W.DshAndroid.openPath)) return;
      // 拦在 React 之前：既别弹出那个空菜单，也别再让服务端去拉桌面程序
      ev.stopPropagation();
      ev.preventDefault();
      W.DshAndroid.openPath(String(path));
    }, true);
  }

  /**
   * 记住"插件页打开之前，我在哪个会话"。
   *
   * 【为什么非记不可】插件页占的是**中间栏**，而 DSH 在插件页打开时
   * **不给任何会话行打 `aria-selected`**（真机实测：进插件页后抽屉里那几行
   * 全都不高亮，返回键处理里再问"当前会话是谁"已经问不出来了）。
   * 0.2.0 的第一版就是栽在这里 —— 找不到目标，于是走了"只把抽屉拉开"的安全退化，
   * 用户看到的就是"按返回了，背景还是插件页"。
   *
   * 所以趁还能看到高亮的时候（每次 apply() 都会跑）把它记下来。
   * 三样都存，按可靠性从高到低用：
   *   row     —— DOM 节点本身（React 按 key 复用元素，切走再回来还是它）
   *   key     —— data-row-key，形如 `session:<uuid>`（不一定有这个属性）
   *   title   —— 标题前 8 个字（节点被重建时的最后一道保险，
   *              只取标题、不碰相对时间，因为时间会从"刚刚"变成"1天"）
   */
  function rememberCurrentSession() {
    var sel = document.querySelector(
      '[data-slot="sidebar"] [role="treeitem"][aria-selected="true"]:not([aria-expanded]),'
      + ' [class*="sidebarCol"] [role="treeitem"][aria-selected="true"]:not([aria-expanded])');
    if (!sel) return;
    W.__dshLastSession = {
      row: sel,
      key: sel.getAttribute('data-row-key') || '',
      title: (sel.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 8),
    };
  }

  var pending = false;
  function scheduleApply() {
    if (pending) return;
    pending = true;
    /*
     * 抽屉正在滑：这一下别抢主线程（见 railSettleAt 的注释）。
     * 低电量模式下 CPU 被系统降频，去抖从 150ms 放宽到 600ms，
     * 避免 AI 流式输出期间每 150ms 就跑一次全套 DOM 查询与布局读写。
     */
    var wait = lowPower ? 600 : 150;
    var now = Date.now();
    if (railSettleAt > now) wait = Math.max(wait, railSettleAt - now + 20);
    setTimeout(function () { pending = false; apply(); }, wait);
  }

  /*
   * ── 下载宿主：blob → base64 → 安卓落盘 ──────────────────────────
   *
   * 为什么需要：WebView 里的 <a download> 与 blob: URL **都没有宿主处理** ——
   * 本工程从来没有 setDownloadListener / DownloadManager，
   * 所以点「下载 Session 日志」只会提示"正在下载"，然后什么都不会发生。
   *
   * blob 的字节只活在页面内存里，安卓侧拿不到，只能由页面读成 base64 交过去。
   * 所以在**点击阶段**接管：拿到 href（blob:）→ fetch 成 ArrayBuffer →
   * base64 → DshAndroid.saveFile(name, b64)。
   *
   * 幂等：W.__dshDownloadPatched。
   */
    /*
   * ══════════════ 主题上报（原生页"跟随 DSH"） ══════════════
   *
   * 用户要求 App 的原生页（手机权限 / 插件市场 / 悬浮球设置…）跟着 **DSH 的主题**走，
   * 不是跟着系统走。原生侧读不到 WebView 里的主题设置，只能由这边探测再推过去。
   *
   * 探测分两步，先准后兜底：
   *   ① 看 <html>/<body> 上有没有 light / dark 的类名或 data-theme —— 准，但 DSH 未必挂；
   *   ② 兜底：**从 body 往上找第一个真正不透明的背景色**，按亮度判深浅。
   *      不能只看 body —— 它的 background 常常是 transparent，解析出 rgba(0,0,0,0)
   *      会被误判成深色（我第一版就栽在这，浅色主题下原生页依旧是黑的）。
   */
  function themeBgLuminance(el) {
    for (var i = 0; i < 12 && el; i++) {
      var bg = '';
      try { bg = getComputedStyle(el).backgroundColor || ''; } catch (e) { bg = ''; }
      var m = bg.match(/rgba?\(\s*(\d+)[,\s]+(\d+)[,\s]+(\d+)(?:[,\s/]+([\d.]+))?/);
      if (m) {
        var a = (m[4] === undefined) ? 1 : parseFloat(m[4]);
        if (a > 0.5) {                       // 透明的不算，继续往上找
          return (0.299 * (+m[1]) + 0.587 * (+m[2]) + 0.114 * (+m[3])) / 255;
        }
      }
      el = el.parentElement;
    }
    return null;
  }

  function detectDshTheme() {
    try {
      var h = document.documentElement, b = document.body;
      var mark = [
        h ? h.className : '', h ? (h.getAttribute('data-theme') || '') : '',
        b ? b.className : '', b ? (b.getAttribute('data-theme') || '') : ''
      ].join(' ').toLowerCase();
      if (/\blight\b/.test(mark) && !/\bdark\b/.test(mark)) return 'light';
      if (/\bdark\b/.test(mark) && !/\blight\b/.test(mark)) return 'dark';
      var lum = themeBgLuminance(b || h);
      if (lum === null) return null;
      return lum > 0.5 ? 'light' : 'dark';
    } catch (e) {
      return null;
    }
  }

  /*
   * 临时探测：把侧边栏「工作区节点」的 DOM 细节打到 console.error（onConsoleMessage
   * 只转发 ERROR/WARNING，所以必须用 error 才进得了 logcat）。
   *
   * 为什么要探：用户要求侧边栏显示**手机上那个文件夹的真名**，而不是 DSH 给的 "root"。
   * 得先知道 DSH 把"工作区名字"和"工作区路径"分别放在哪（文本节点？title？aria-label？
   * data-row-key？），否则只能靠猜。
   */
  function dumpWorkspaceNodes() {
    try {
      var lines = [];
      var all = document.querySelectorAll('[class*="sidebarCol"] [role="treeitem"][aria-expanded]');
      lines.push('workspace-nodes=' + all.length);
      for (var i = 0; i < all.length && i < 8; i++) {
        var n = all[i];
        lines.push('--- #' + i + ' ---');
        lines.push('text=' + (n.textContent || '').trim().slice(0, 60));
        lines.push('title=' + (n.getAttribute('title') || ''));
        lines.push('aria=' + (n.getAttribute('aria-label') || ''));
        lines.push('key=' + (n.getAttribute('data-row-key') || ''));
        lines.push('parentTitle=' + ((n.parentElement && n.parentElement.getAttribute('title')) || ''));
        lines.push('html=' + (n.outerHTML || '').slice(0, 900));
      }
      var inp = document.querySelector('input[type="text"]');
      lines.push('inputValue=' + (inp ? (inp.value || '') : '(none)'));
      lines.push('inputAria=' + (inp ? (inp.getAttribute('aria-label') || '') : ''));
      lines.push('url=' + location.href);
      var text = lines.join('\\n');
      /*
       * 走 saveFile 桥落盘到 /sdcard/Download/Tdsh/wsdump.txt —— logcat 那条路
       * 实测收不到页面 console（WebChromeClient 的转发没进 logcat），文件最稳。
       * 中文必须先 encodeURIComponent 再 btoa，否则 btoa 直接抛 InvalidCharacterError。
       */
      if (window.DshAndroid && window.DshAndroid.saveFile) {
        window.DshAndroid.saveFile('wsdump.txt',
          btoa(unescape(encodeURIComponent(text))));
      }
    } catch (e) {
      try {
        if (window.DshAndroid && window.DshAndroid.saveFile) {
          window.DshAndroid.saveFile('wsdump-err.txt', btoa('err: ' + e));
        }
      } catch (e2) { }
    }
  }

  /*
   * ══════════ 工作区名 = 手机上的文件夹真名 ══════════
   *
   * 用户的要求：界面上那个「root」要显示成**他选的那个手机文件夹的名字**。
   * （对话页顶部的芯片、左侧抽屉里的分组，两处都是同一个名字。）
   *
   * 为什么 DOM 里拿不到：把工作区节点的 outerHTML 抓下来看过，长这样 ——
   *   <div class="…_projectRow" data-row-key="workspace:53ad8457-f464-…"
   *        role="treeitem" aria-expanded="true">…图标… root</div>
   * 键是**工作区 UUID**，整棵 DOM 里没有任何路径。
   *
   * 为什么真名是 dsh 而不是 root：容器里那个工作区路径是 `/root`，
   * 而它其实是把手机的 /sdcard/dsh 挂进去的 —— DSH 只是照实显示**容器路径的末段**。
   * 所以由原生通过 DshAndroid.workspaceName() 把手机侧真名告诉网页。
   */
  var WS_NAME_KEY = 'dsh_ws_real_name';
  var WS_NAME_CACHE = null;

  /** 取手机侧工作区文件夹名（走原生桥，拿不到就返回 null）。 */
  function realWorkspaceName() {
    if (WS_NAME_CACHE) return WS_NAME_CACHE;
    try {
      if (window.DshAndroid && window.DshAndroid.workspaceName) {
        var n = window.DshAndroid.workspaceName();
        if (n) { WS_NAME_CACHE = String(n); return WS_NAME_CACHE; }
      }
    } catch (e) { }
    // 兜底：用户在我们选择器里点"选择此目录"时记下来的那一层名字
    try { return localStorage.getItem('dsh_ws_picked_name'); } catch (e) { return null; }
  }

  /** 在 choosePath 里调用：记住用户选的这个文件夹叫什么（桥返回空时的兜底）。 */
  function rememberPickedFolder(path) {
    try {
      var p = String(path || '').replace(/\/+$/, '');
      var name = p.split('/').pop();
      if (name) localStorage.setItem('dsh_ws_picked_name', name);
    } catch (e) { }
  }

  /**
   * 把一个元素里的**纯文本节点**换成新名字（不碰图标/角标）。
   *
   * ⚠️ 必须**递归**找文本节点。第一版只扫直接子节点，结果对话页那个芯片纹丝不动 ——
   * DSH 的结构是 <button><span>图标</span><span>root</span><svg/></button>，
   * "root" 是**孙节点**里的文本，扫一层根本找不到（而且 button.textContent 恰好是
   * "root"，条件判断会通过，于是静默失败，最难查）。
   */
  function rewriteText(el, want) {
    if (!el) return false;
    var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, null, false);
    var nd;
    while ((nd = walker.nextNode())) {
      if ((nd.nodeValue || '').trim() === 'root') {
        nd.nodeValue = want;
        return true;
      }
    }
    return false;
  }

  /**
   * 全量扫一遍：把「root」改成手机侧真名。
   *
   * <p>⚠️ 只做一次性的扫描，由下面的 MutationObserver 在**绘制之前**调用。
   * 不能再挂 1.2 秒的 setInterval —— 那样用户会亲眼看到
   * 「拉开抽屉 → 写着 root → 一秒后自己变成 dsh」，
   * 录屏里 f07(t≈1.17s) 是 root、f13(t≈2.17s) 已经变成 dsh，
   * 就是这个定时器造成的。
   */
  function sweepWorkspaceNames() {
    try {
      var want = realWorkspaceName();
      if (!want || want === 'root') return;

      // ① 左侧抽屉：工作区分组行（role=treeitem + aria-expanded）
      var rows = document.querySelectorAll(
        '[class*="sidebarCol"] [role="treeitem"][aria-expanded]');
      for (var i = 0; i < rows.length; i++) rewriteText(rows[i], want);

      /*
       * ② 对话页顶部那个「📁 root ⌄」芯片。
       *
       * ⚠️ 2026-10-21：这里原来是 `querySelectorAll('button, [role="button"]')`
       * —— **扫整页的每一个按钮**，每个还读一次 textContent。长会话里工具卡片、
       * 消息操作条全是按钮，一次就是几百个；而这个函数由 DOM 变动触发，
       * 从「插件 / 自动化任务」页返回时整块内容重排 → 连跑好几次。
       * 这就是用户报的"从自动化、插件页面退出来也会卡顿"的主要来源之一。
       *
       * 现在只扫**顶部那一条**（芯片本来就在那儿）。
       */
      var heads = document.querySelectorAll(
        '[class*="titleRow"],[class*="headerRow"],[class*="topBar"],[class*="chatHeader"]');
      for (var h = 0; h < heads.length; h++) {
        var hb = heads[h].querySelectorAll('button, [role="button"]');
        for (var k = 0; k < hb.length; k++) {
          if ((hb[k].textContent || '').trim() !== 'root') continue;
          rewriteText(hb[k], want);
        }
      }
      /*
       * 兜底：DSH 哪天把这几个类名全改了，上面的选择器就一个都命中不了。
       * 此时退化成"只看屏幕最上面 240px 内的按钮"，仍然是**有界的**，
       * 不会回到扫整页那种开销。
       */
      if (heads.length === 0) {
        var all = document.querySelectorAll('button');
        for (var m = 0; m < all.length; m++) {
          if ((all[m].textContent || '').trim() !== 'root') continue;
          try { if (all[m].getBoundingClientRect().top > 240) continue; } catch (e2) { }
          rewriteText(all[m], want);
        }
      }
    } catch (e) { }
  }

  function patchWorkspaceNames() {
    if (window.__dshWsNamePatched) return;
    window.__dshWsNamePatched = true;

    /*
     * 用 MutationObserver 而不是定时器 —— 这是修「名字自己跳」的关键。
     *
     * MutationObserver 的回调在**同一次任务里、绘制之前**执行，
     * 所以「节点插入 → 我们改名 → 浏览器绘制」是同帧完成的，用户看不到中间态；
     * 而 setInterval 最快也要等下一轮，必然先画出 root 再改。
     *
     * 回调里再套一层 requestAnimationFrame：rAF 回调在样式/布局计算前后各跑一次，
     * 能兜住"React 在本帧稍后又重建了一次节点"的情况。
     */
    try {
      /*
       * 便宜的准入判断：只有变动落在「抽屉 / 顶栏」这块范围里才值得扫。
       *
       * 插件页、自动化任务页整块换掉时会砸下上百条 mutation，全都不加分辨地
       * 触发一次扫描，就是"退出来卡一下"的主要来源（2026-10-21 实测）。
       * 这里只 closest 几次，成本可以忽略。
       */
      function worthSweeping(muts) {
        var SEL = '[class*="sidebarCol"],[class*="titleRow"],[class*="headerRow"],[class*="topBar"]';
        var n = Math.min(muts.length, 40);
        for (var i = 0; i < n; i++) {
          var m = muts[i];
          try {
            if (m.target && m.target.closest && m.target.closest(SEL)) return true;
          } catch (e) { }
          var add = m.addedNodes;
          for (var j = 0; add && j < add.length && j < 4; j++) {
            var an = add[j];
            try {
              if (an && an.nodeType === 1 && an.closest && an.closest(SEL)) return true;
            } catch (e2) { }
          }
        }
        return false;
      }

      var obs = new MutationObserver(function (muts) {
        if (window.__dshWsSweeping) return;
        if (!worthSweeping(muts)) return;
        window.__dshWsSweeping = true;
        try { sweepWorkspaceNames(); } catch (e) { }
        window.__dshWsSweeping = false;
      });
      /*
       * 只观察子节点与角色属性：观察 characterData 会让我们自己的改名再次触发回调，
       * 虽然有 __dshWsSweeping 挡着，但没必要制造自激。
       */
      obs.observe(document.documentElement, {
        childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'aria-expanded']
      });
      window.__dshWsObserver = obs;
    } catch (e) { }

    // 首屏 + 兜底：有些节点是"带内容插入"的，observer 已经覆盖；
    // 这里只在启动瞬间补两次，之后靠 observer + 一条低频保险。
    requestAnimationFrame(sweepWorkspaceNames);
    setTimeout(sweepWorkspaceNames, 800);
    /*
     * 低频保险：观察器那道准入判断会漏掉"整体替换"这类变动
     * （新节点是个大容器，自己不带 sidebarCol/titleRow 类，closest 判不出来）。
     * 5 秒一次的带界扫描开销可以忽略（现在只扫抽屉和顶栏那一小圈），
     * 但能保证名字最终一定正确。
     */
    every(guarded(sweepWorkspaceNames), 5000);
  }

  function patchThemeReport() {
    if (window.__dshThemePatched) return;
    window.__dshThemePatched = true;

    var last = null;
    var lastBg = null;
    function readPageBgArgb() {
      try {
        var cands = [
          document.querySelector('[data-dsh-frame]'),
          document.getElementById('root') && document.getElementById('root').firstElementChild,
          document.getElementById('root'),
          document.body,
          document.documentElement
        ];
        for (var i = 0; i < cands.length; i++) {
          var el = cands[i];
          if (!el) continue;
          var bg = getComputedStyle(el).backgroundColor || '';
          var m = bg.match(/rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)(?:\s*,\s*([0-9.]+))?\s*\)/i);
          if (!m) continue;
          var a = m[4] === undefined ? 1 : parseFloat(m[4]);
          if (a < 0.92) continue;
          var r = parseInt(m[1], 10) & 255;
          var g = parseInt(m[2], 10) & 255;
          var b = parseInt(m[3], 10) & 255;
          return ((0xFF << 24) | (r << 16) | (g << 8) | b) | 0;
        }
      } catch (e) { }
      return 0;
    }
    function report() {
      try {
        if (window.DshAndroid && window.DshAndroid.setTheme) {
          var t = detectDshTheme();
          if (t && t !== last) {
            last = t;
            window.DshAndroid.setTheme(t);
          }
        }
        if (window.DshAndroid && window.DshAndroid.setPageBgColor) {
          var argb = readPageBgArgb();
          if (argb !== 0 && argb !== lastBg) {
            lastBg = argb;
            window.DshAndroid.setPageBgColor(argb);
          }
        }
      } catch (e) { }
    }

    report();
    // 主题切换是 DOM 变动，监听属性 + 定时兜底（切的交互路径不止一条，定时最省心也最稳）
    try {
      new MutationObserver(function () { report(); })
        .observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
    } catch (e) { }
    try {
      new MutationObserver(function () { report(); })
        .observe(document.body, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
    } catch (e) { }
    every(guarded(report), 4000);
  }

function patchDownloads() {
    if (W.__dshDownloadPatched) return;
    var A = window.DshAndroid;
    if (!A || !A.saveFile) return;          // 桥未就绪：下次 apply 再来
    W.__dshDownloadPatched = true;

    function b64(buf) {
      var bytes = new Uint8Array(buf), s = '', CH = 0x8000;
      for (var i = 0; i < bytes.length; i += CH) {
        s += String.fromCharCode.apply(null, bytes.subarray(i, i + CH));
      }
      return btoa(s);
    }

    /** 把 blob:/data: URL（或 Blob）读成字节交给安卓。返回是否已接管。 */
    function save(src, name) {
      try {
        var p;
        if (src instanceof Blob) p = src.arrayBuffer();
        else if (typeof src === 'string' && /^(blob|data):/.test(src)) {
          p = fetch(src).then(function (r) { return r.arrayBuffer(); });
        } else return false;
        p.then(function (buf) {
          var res = A.saveFile(name || 'dsh-export', b64(buf));
          if (res && String(res).indexOf('ERROR') === 0) report('下载失败：' + res);
        })['catch'](function (e) { report('下载失败：' + e); });
        return true;
      } catch (e) { return false; }
    }
    W.__dshSaveBlob = save;

    /*
     * 主路径：包 HTMLAnchorElement.prototype.click。
     *
     * 为什么不用事件委托：导出代码常常是 createElement('a') 之后直接 .click()，
     * 这个 a **从来没进过文档**，document 上的捕获监听根本收不到事件。
     */
    var proto = window.HTMLAnchorElement && HTMLAnchorElement.prototype;
    if (proto && !proto.click.__dshWrapped) {
      var origClick = proto.click;
      var wc = function () {
        try {
          var href = this.getAttribute('href') || '';
          var hasDl = this.hasAttribute('download');
          if (hasDl && /^(blob|data):/.test(href)) {
            if (save(href, this.getAttribute('download') || 'dsh-export')) return;
          }
        } catch (e) { /* 落回原生 */ }
        return origClick.apply(this, arguments);
      };
      wc.__dshWrapped = true;
      proto.click = wc;
    }

    /* 兜底：进了文档的 <a download> 用捕获阶段拦（避免浏览器自行发起无宿主的下载） */
    document.addEventListener('click', function (ev) {
      var a = ev.target && ev.target.closest ? ev.target.closest('a[download]') : null;
      if (!a) return;
      var href = a.getAttribute('href') || '';
      if (!/^(blob|data):/.test(href)) return;
      if (save(href, a.getAttribute('download') || 'dsh-export')) {
        ev.preventDefault();
        ev.stopPropagation();
      }
    }, true);
  }

  /*
   * ── 剪贴板降级 ──────────────────────────────────────────────────
   *
   * 为什么需要：WebView 里 navigator.clipboard 经常不可用（非安全上下文 / 权限被拒）。
   * DSH 有两条复制路径：
   *   · 通用复制：先 clipboard、失败退 document.execCommand('copy') —— 能活
   *   · 文件复制：**只用 clipboard，没有退路** —— 于是"文档里的字复制不出来"
   * 这里把 clipboard.writeText 包一层：失败就落到安卓桥。
   *
   * 幂等：W.__dshClipboardPatched。
   */
  function patchClipboard() {
    if (W.__dshClipboardPatched) return;
    var A = window.DshAndroid;
    if (!A || !A.copyText) return;
    W.__dshClipboardPatched = true;

    function viaAndroid(text) {
      try { return String(A.copyText(text == null ? '' : text)) === 'OK'; }
      catch (e) { return false; }
    }

    var cb = navigator.clipboard;
    if (cb && typeof cb.writeText === 'function' && !cb.writeText.__dshWrapped) {
      var orig = cb.writeText.bind(cb);
      var w = function (text) {
        return orig(text)['catch'](function (e) {
          if (viaAndroid(text)) return;
          throw e;
        });
      };
      w.__dshWrapped = true;
      try { cb.writeText = w; } catch (e) { /* 只读就算了，下面还有事件兜底 */ }
    } else if (!cb) {
      /* clipboard 对象整体不存在时补一个 */
      try {
        Object.defineProperty(navigator, 'clipboard', {
          configurable: true,
          value: {
            writeText: function (t) {
              return viaAndroid(t) ? Promise.resolve() : Promise.reject(new Error('copy failed'));
            }
          }
        });
      } catch (e) { }
    }

    /*
     * 再兜一层：用户手动选字 Ctrl/Cmd+C 或右键复制时，
     * 把选中的文本也镜像进系统剪贴板 ——
     * WebView 自带的复制只落在它自己的剪贴板里，别的应用读不到。
     */
    document.addEventListener('copy', function () {
      try {
        var sel = window.getSelection ? String(window.getSelection()) : '';
        if (sel) viaAndroid(sel);
      } catch (e) { }
    }, true);
  }

  function apply() {
    ensureViewport();
    ensureStyle();
    tagOverlayState();
    var narrow = narrowNow();
    root.setAttribute('data-dsh-mobile', narrow ? '1' : '0');
    /*
     * 0.2.2 换了整套外壳：侧栏不再是栅格里的 sidebarCol 列，而是
     * div[data-slot="sidebar"] > div[role="dialog"][aria-label="导航"]，
     * 由 DSH 自己的窄屏抽屉逻辑（data-sidebar-drawer / data-sidebar-collapsed）控制。
     *
     * 本补丁那套「fixed 280px 抽屉 + 自己写 data-dsh-rail-hidden」是按旧结构写的，
     * 套到新结构上会把侧栏推出屏幕、又因为 :has(>nav) 误判成设置弹窗，
     * 于是**会话列表整个消失**（2026-11-05 用户报障）。
     * 这里打个标记，让旧结构的侧栏 CSS 全部失效，新结构交给 DSH 自己的抽屉，
     * 本补丁只保留鲸鱼按钮与其它（设置弹窗、输入框等）改造。
     */
    var v22 = !!document.querySelector('[data-slot="sidebar"]');
    if (v22) {
      root.setAttribute('data-dsh-v22', '1');
      /*
       * 0.2.1-rc.x 与 0.2.2-rc.1+ 的外壳判据：
       * 直接查 DOM 上的 [data-sidebar-drawer]（不依赖 patchSidebar() 先打 data-dsh-frame，
       * 消除首帧竞态与宽屏漏判）。
       */
      try {
        var sideNode = document.querySelector('[class*="sidebarCol"]') || document.querySelector('[data-slot="sidebar"]');
        var frD = document.querySelector('[data-dsh-frame]')
               || (sideNode ? sideNode.parentElement : null)
               || document.querySelector('[data-sidebar-drawer]');
        var hasDrawer = !!(document.querySelector('[data-sidebar-drawer]')
                        || (frD && frD.hasAttribute('data-sidebar-drawer')));
        if (hasDrawer) {
          root.removeAttribute('data-dsh-v21');
          root.setAttribute('data-dsh-v22real', '1');
        } else {
          root.setAttribute('data-dsh-v21', '1');
          root.removeAttribute('data-dsh-v22real');
        }
      } catch (e0) { }
      /*
       * v21 的抽屉是我们自己 fixed 出来的，**上边界要和正文对齐**：
       * 正文靠 body 的 padding-top 让开状态栏（padForStatusBar 算的），
       * 而 fixed 元素不吃 body 的 padding —— 不补这一下，抽屉顶会顶进状态栏里，
       * 顶部那行「deepseek HARNESS」被裁掉（2026-11-05 用户：抽屉整体太高了）。
       */
      try {
        if (root.getAttribute('data-dsh-v21') === '1') {
          var pnl21 = document.querySelector('[data-slot="sidebar"] > *');
          if (pnl21) {
            var padTop21 = Math.max(0, Math.round(parseFloat(getComputedStyle(document.body).paddingTop) || 0));
            var wantTop = padTop21 + 'px';
            if (pnl21.style.top !== wantTop) {
              pnl21.style.setProperty('top', wantTop, 'important');
              pnl21.style.setProperty('height', 'calc(100% - ' + wantTop + ')', 'important');
            }
          }
        }
      } catch (e1) { }
      /*
       * 插件 / 自动化任务这类**整页视图**（2026-11-05 用户：「插件这个界面整体太偏下」）：
       * 0.2.2 把它们放在主面板里，主面板顶部给标题栏 + 视图 tab 留了 ~80px chrome，
       * 于是页面从第二条横线下面才开始，上面空一大条。
       * 这里量出页面顶部到底差多少，直接用负 margin 顶上去 —— 不写死 80，
       * 换机型/换字号都不会错位。
       */
      try {
        /*
         * 统一识别主面板的整页视图（内置自动化/插件页 + Purge 等任意第三方整页插件）：
         * 1) 优先匹配显式 section[class*="page"] 或 [data-plugin-panel]；
         * 2) 若 [data-slot="main"] 内当前没有聊天输入框也没有对话滚动流，
         *    则其可见主面板子元素同样视为第三方插件整页视图，自动挂载「‹ 返回」胶囊与系统返回键支持。
         */
        var findMainFullPage = function () {
          // 0) DSH 0.3.0 原生全局整页标记（连接器 / 插件市场 / 定时任务 / Agent 预设 / Forge 等）
          var gp = document.querySelector('[data-dsh-frame] [data-global-panel]');
          if (gp) {
            var gpr = gp.getBoundingClientRect ? gp.getBoundingClientRect() : null;
            if (gpr && gpr.width > 120 && gpr.height > 120) return gp;
          }
          var direct = document.querySelector('[data-slot="main"] > section[class*="page"],'
                                            + ' [data-slot="main"] > [data-plugin-panel]');
          if (direct) {
            var dr = direct.getBoundingClientRect ? direct.getBoundingClientRect() : null;
            if (dr && dr.width > 120 && dr.height > 120) return direct;
          }
          var mainSlot = document.querySelector('[data-slot="main"]');
          if (!mainSlot) return null;
          if (mainSlot.querySelector('[contenteditable="true"],[data-conversation-scroll],[data-composer-seat]')) {
            return null;
          }
          var kids = mainSlot.children;
          for (var ci = 0; ci < kids.length; ci++) {
            var k = kids[ci];
            if (!k || k.nodeType !== 1) continue;
            var kr = k.getBoundingClientRect ? k.getBoundingClientRect() : null;
            if (kr && kr.width > 160 && kr.height > 200) return k;
          }
          return null;
        };
        W.__dshFindMainFullPage = findMainFullPage;
        var pg = findMainFullPage();
        var prev = W.__dshShiftEl;
        if (prev && prev !== pg) {
          try {
            prev.style.removeProperty('margin-top');
            prev.style.removeProperty('padding-top');
            prev.style.removeProperty('min-height');
          } catch (e0) { }
          W.__dshShiftEl = null;
        }
        var pgVisible = !!pg;
        if (document.body) {
          if (pgVisible && narrow) {
            if (document.body.getAttribute('data-dsh-fullpage') !== '1') {
              document.body.setAttribute('data-dsh-fullpage', '1');
            }
          } else if (document.body.hasAttribute('data-dsh-fullpage')) {
            document.body.removeAttribute('data-dsh-fullpage');
          }
        }
        if (pg && pgVisible && narrow) {
          /*
           * 整页视图顶部避让（含边到边安全区 + 左上角鲸鱼与「‹ 返回」胶囊，不压住页面标题）。
           * DSH 0.3.0 的 [data-global-panel] 已通过 CSS 规则精确设置 padding-top，无需再叠加 margin-top。
           */
          if (!pg.hasAttribute('data-global-panel')) {
            var fr = document.querySelector('[data-dsh-frame]');
            var base = fr ? Math.max(0, fr.getBoundingClientRect().top) : 0;
            var e2ePad = parseFloat(document.documentElement.style.getPropertyValue('--dsh-top-pad') || '0') || 0;
            var target = Math.max(base, e2ePad) + 54;
            var curM = parseFloat(pg.style.marginTop || '0') || 0;
            var natural = pg.getBoundingClientRect().top - curM;
            var want = target - natural;
            if (want < -24) want = -24;
            if (want > 96) want = 96;
            if (Math.abs(want) < 2) {
              if (pg.style.marginTop) pg.style.removeProperty('margin-top');
            } else {
              var wantPx = Math.round(want) + 'px';
              if (pg.style.marginTop !== wantPx) pg.style.setProperty('margin-top', wantPx, 'important');
            }
            if (pg.style.minHeight) pg.style.removeProperty('min-height');
            W.__dshShiftEl = pg;
          }
        }
        // 确保整页视图顶部「‹ 返回」胶囊按钮已挂载
        if (narrow && document.body && !document.getElementById('dsh-page-back-btn')) {
          var pb = document.createElement('button');
          pb.id = 'dsh-page-back-btn';
          pb.type = 'button';
          pb.setAttribute('aria-label', '返回对话');
          pb.textContent = '‹ 返回';
          pb.addEventListener('click', function (ev) {
            ev.preventDefault();
            ev.stopPropagation();
            if (W.__dshHandleBack) W.__dshHandleBack();
          }, true);
          document.body.appendChild(pb);
          if (W.__dshSyncRailPin) W.__dshSyncRailPin(false);
        }
      } catch (e) { }
      /*
       * 头部左侧图标接管成抽屉开关（见样式表 body[data-dsh-header-lead="1"]）。
       *
       * 用户手机上 0.2.2 会在标题左侧画一枚方形鲸鱼徽标，位置和我们的浮动鲸鱼
       * 完全重合：两个图标叠在一起像"畸形"，而且用户按的常常是**它**（它不是按钮，
       * 按了没反应）—— 这就是"按按钮按不出抽屉"的另一半。
       * 现在：徽标在 → 藏掉浮动鲸鱼，把徽标本身变成开关；徽标不在 → 浮动鲸鱼照旧。
       */
      try {
        var isReal22 = root.getAttribute('data-dsh-v22real') === '1';
        var lead = isReal22 ? document.querySelector('header[class*="header"] > [class*="headerLeading"]') : null;
        var lr = lead ? lead.getBoundingClientRect() : null;
        // 只在真 0.2.2+ 上接管"看着像图标、但本身不可点"的那种（里面已经有 button/a 就不抢）
        var usable = !!(isReal22 && lr && lr.width >= 20 && lr.height >= 20
                      && !lead.querySelector('button,a,input'));
        var leadVal = usable ? '1' : '0';
        if (document.body && document.body.getAttribute('data-dsh-header-lead') !== leadVal) {
          document.body.setAttribute('data-dsh-header-lead', leadVal);
        }
        if (usable && !lead.__dshRailTap) {
          lead.__dshRailTap = 1;
          lead.style.cursor = 'pointer';
          lead.addEventListener('click', function (ev) {
            ev.preventDefault();
            ev.stopPropagation();
            requestRail(false, true);
          }, true);
        }
      } catch (e) { }
      /*
       * 0.2.2 给侧栏列写的是**内联**的 padding-top:32px !important，
       * 内联 !important 连 CSS 的 !important 都盖不过去，只能在 JS 里清掉。
       * 不清的话抽屉顶部永远空出一条，看起来像透光（用户 2026-11-05 报的）。
       */
      /*
       * React 每次重渲染都会把它写回去（实测手删 1.5 秒内就回来），
       * 所以只能挂一个很轻的轮询一直擦 —— 只在真的有这个内联值时才动 DOM。
       */
      /*
       * ⚠️ 这里**不要**去删它的内联 padding-top（2026-11-05 用户报「抽屉在抽搐」）。
       * React 每次重渲染都会把 padding-top:32px !important 写回来，
       * 我们删一次它补一次 —— 抽屉就在 32px 上来回跳，看起来像抽搐。
       * 顶部那条缝改用 CSS 负 margin 补（见样式表里的 margin-top:-32px），不碰内联样式。
       */
    } else {
      root.removeAttribute('data-dsh-v22');
      root.removeAttribute('data-dsh-v21');
      root.removeAttribute('data-dsh-v22real');
    }
    /*
     * 强制窄屏版式（2026-11-25）：补丁判定为手机，但 DSH 原生的
     * @media (max-width:767px) 没命中（viewport 异常、桌面模式、显示大小被调小），
     * 设置页就会退回桌面左右两栏。这时给 html 打 data-dsh-force-narrow="1"，
     * 由样式表里仅限 [data-dsh-mobile][data-dsh-v22][data-dsh-force-narrow] 的规则接管；
     * 原生命中（或不是手机）时移除，完全不影响原生版式。
     */
    try {
      var nativeNarrow = !!(window.matchMedia && window.matchMedia('(max-width:767px)').matches);
      if (narrow && !nativeNarrow) {
        if (root.getAttribute('data-dsh-force-narrow') !== '1') root.setAttribute('data-dsh-force-narrow', '1');
      } else if (root.hasAttribute('data-dsh-force-narrow')) {
        root.removeAttribute('data-dsh-force-narrow');
      }
    } catch (eFn) { }
    /*
     * 宽屏上把手机那套抽屉状态**清干净**（2026-10-21）。
     *
     * 老版本在平板里点过会话之后会把 data-dsh-rail-hidden 写成 1，而那条 transform
     * 不加限定、会把内联侧边栏推出屏幕 —— 之后界面就卡在"聊天挤成窄缝、侧边栏没了"
     * 的样子（重开 App 才会好）。这里的清理让受影响的人**刷新一次就恢复**，
     * 也让"从手机模式切到平板宽度"这种旋转场景不会残留状态。
     */
    if (!narrow && document.body && document.body.hasAttribute('data-dsh-rail-hidden')) {
      document.body.removeAttribute('data-dsh-rail-hidden');
    }

    /*
     * 与宽度无关的修补 —— 平板（>= 700px）同样要生效。
     *
     * 以前这里是 `if (!narrow) return;`，等于把平板用户直接放过去了：
     * 他们拿到的是一个"完全没打过补丁"的 DSH —— 回车会直接发送、
     * 「添加工作区」对话框里没有手机目录快捷入口、落地页右上角还挂着一个
     * 多余的侧边栏按钮。这三件事跟窄屏布局毫无关系，所以无条件执行。
     */
    markLanding();
    patchComposerEnter();
    // 退格键删附件（附件卡片在编辑器外面，DSH 自己不认退格）
    patchComposerBackspace();
    patchWorkspacePicker();
    // 「在默认程序中打开 / 打开方式」→ 交给安卓（与屏幕宽度无关，平板同样需要）
    patchOpenInApp();
    /*
     * 下载与剪贴板 —— 同样与宽度无关。
     *
     * 这两件是"宿主能力缺口"，不是布局问题：
     *   · 下载：WebView 里的 <a download> / blob 没有宿主，点了只会提示"正在下载"然后没反应
     *   · 剪贴板：navigator.clipboard 在 WebView 里常不可用，而 DSH 的文件复制没有 execCommand 退路
     * 所以它们必须在 apply() 的无条件段里，且自身幂等。
     */
    patchDownloads();
    patchClipboard();
    /*
     * 账号登录用的 window.open 守卫 —— 必须无条件装（平板/手机都会点到「登录」）。
     * 装晚了也没关系：DSH 是在点击那一刻才调 window.open，不是加载时缓存的。
     */
    patchWindowOpen();
    /*
     * 主题上报 —— 用户要求原生页"跟随 DSH"而不是跟随系统。
     *
     * 这是唯一能知道 DSH 当前主题的地方（原生侧读不到 WebView 里的主题设置），
     * 所以由这边探测、通过 AppBridge.setTheme 推给安卓。必须无条件跑。
     */
    /*
     * ── 状态栏高度缓存 + 幂等定时校准（2026-11-27 关键性能修复）──
     *
     * ⚠️ 此前 pinRailBelowStatusBar() 与 padForStatusBar() 直接写在 apply() 里且没有幂等守卫：
     * 每次 DOM 变动触发 apply() 都会**新泄露 2 个永久 setInterval(2000ms)**！
     * 聊几分钟就会堆积数百个定时器，同时高频同步调 DshAndroid.statusBarHeight()/isLightTheme()
     * 跨进程桥并无条件 setProperty 强制重排 —— 在低电量降频下直接把 WebView 卡死。
     *
     * 现在：① 各自加幂等守卫，整个页面只挂一次定时器和 resize 监听；
     * ② statusBarHeight 缓存（仅在尺寸/方向变化时刷新），消除每拍同步 IPC；
     * ③ 仅在实际内联样式值变化或被 React 冲掉时才 setProperty，避免无效重排。
     */
    var cachedStatusBarH = -1;
    var pushedSafeTopCss = -1;
    var pushedHardSafe = null;
    function hasNativeTopInset() {
      if (pushedHardSafe !== null) return pushedHardSafe;
      try {
        return !!(window.DshAndroid && typeof window.DshAndroid.hasNativeTopInset === 'function'
            && window.DshAndroid.hasNativeTopInset());
      } catch (e) { return false; }
    }
    function hasEdgeToEdgeTop() {
      if (pushedHardSafe !== null) return !pushedHardSafe;
      try {
        return !!(window.DshAndroid && typeof window.DshAndroid.hasEdgeToEdgeTop === 'function'
            && window.DshAndroid.hasEdgeToEdgeTop());
      } catch (e) { return false; }
    }
    function readStatusBarHeight(force) {
      if (!force && cachedStatusBarH >= 0) return cachedStatusBarH;
      try {
        if (window.DshAndroid && window.DshAndroid.statusBarHeight) {
          cachedStatusBarH = window.DshAndroid.statusBarHeight() || 0;
          return cachedStatusBarH;
        }
      } catch (e) { }
      return 0;
    }
    function readSafeTopCss(force) {
      if (pushedSafeTopCss >= 0 && !force) return pushedSafeTopCss;
      try {
        if (window.DshAndroid && typeof window.DshAndroid.safeTopCssPx === 'function') {
          var v = window.DshAndroid.safeTopCssPx();
          if (typeof v === 'number' && v >= 0) {
            pushedSafeTopCss = v;
            return v;
          }
        }
      } catch (e) { }
      var h = readStatusBarHeight(force);
      if (h <= 0) return 0;
      return Math.max(0, Math.ceil(h / (window.devicePixelRatio || 1)));
    }
    W.__dshSetSafeTop = function (cssPx) {
      try {
        var n = Math.max(0, Math.round(Number(cssPx) || 0));
        pushedSafeTopCss = n;
        if (W.__dshSyncStatusPad) W.__dshSyncStatusPad(false);
        if (W.__dshSyncRailPin) W.__dshSyncRailPin(false);
      } catch (e) { }
    };
    W.__dshSetTopMode = function (hardSafe, cssPx) {
      try {
        pushedHardSafe = !!hardSafe;
        var n = Math.max(0, Math.round(Number(cssPx) || 0));
        pushedSafeTopCss = n;
        if (W.__dshSyncStatusPad) W.__dshSyncStatusPad(false);
        if (W.__dshSyncRailPin) W.__dshSyncRailPin(false);
      } catch (e) { }
    };
    if (!W.__dshRailPinPatched) {
      W.__dshRailPinPatched = true;
      var syncRailPin = function (forceH) {
        try {
          var el = document.getElementById('dsh-rail-btn');
          if (!el) return;
          var nativeTop = hasNativeTopInset();
          var e2eTop = hasEdgeToEdgeTop();
          var btnH = 36;
          var wantNum = -1;
          /*
           * 优先按实际对话标题行（titleRow）几何中心严格对齐（2026-12-11）：
           * 不管安全区多高、标题行字号多大，鲸鱼圆心始终与对话标题及右侧图标垂直居中齐平。
           */
          try {
            var trEl = document.querySelector('[data-dsh-frame] header[class*="header"] [class*="titleRow"],'
                + ' [data-slot="main"] header [class*="titleRow"],'
                + ' [class*="titleRow"]');
            if (trEl) {
              var trRect = trEl.getBoundingClientRect ? trEl.getBoundingClientRect() : null;
              var minTop = e2eTop ? Math.max(0, readSafeTopCss(forceH) - 2) : 0;
              if (trRect && trRect.height >= 24 && trRect.height <= 76 && trRect.top >= minTop - 4) {
                wantNum = Math.max(minTop + 2, Math.round(trRect.top + (trRect.height - btnH) / 2));
              }
            }
          } catch (eTr) { }
          var want;
          if (wantNum >= 0) {
            want = wantNum + 'px';
          } else if (nativeTop) {
            want = '3px';
          } else if (e2eTop) {
            want = (readSafeTopCss(forceH) + 3) + 'px';
          } else {
            var h = readStatusBarHeight(forceH);
            if (h <= 0) return;
            var railBase = Math.max(0, Math.ceil(h / (window.devicePixelRatio || 1)));
            want = (railBase + 3) + 'px';
          }
          if (el.style.top !== want) el.style.setProperty('top', want, 'important');
          var light = true;
          try {
            if (window.DshAndroid && window.DshAndroid.isLightTheme) light = window.DshAndroid.isLightTheme();
          } catch (e) { }
          var themeKey = light ? 'L' : 'D';
          // 只有内联样式缺失（例如退后台被 React 冲掉）或主题真的变了才写，避免 CSSOM 序列化差异导致每拍重写
          if (el.dataset.dshPinTheme !== themeKey || !el.style.backgroundColor) {
            var bg = light ? 'rgba(255,255,255,.94)' : 'rgba(58,62,72,.92)';
            var fg = light ? '#3b6ef5' : '#8fb4ff';
            var bd = light ? 'rgba(0,0,0,.07)' : 'rgba(255,255,255,.14)';
            el.style.setProperty('background', bg, 'important');
            el.style.setProperty('color', fg, 'important');
            el.style.setProperty('border-color', bd, 'important');
            el.dataset.dshPinTheme = themeKey;
          }
          var pbtn = document.getElementById('dsh-page-back-btn');
          if (pbtn) {
            var pTop = (parseFloat(want) + 2) + 'px';
            if (pbtn.style.top !== pTop) pbtn.style.setProperty('top', pTop, 'important');
            if (pbtn.dataset.dshPinTheme !== themeKey || !pbtn.style.backgroundColor) {
              pbtn.style.setProperty('background', light ? 'rgba(255,255,255,.94)' : 'rgba(58,62,72,.92)', 'important');
              pbtn.style.setProperty('color', light ? '#1f2937' : '#f3f4f6', 'important');
              pbtn.style.setProperty('border-color', light ? 'rgba(0,0,0,.10)' : 'rgba(255,255,255,.16)', 'important');
              pbtn.dataset.dshPinTheme = themeKey;
            }
          }
        } catch (e) { }
      };
      W.__dshSyncRailPin = syncRailPin;
      syncRailPin(true);
      every(guarded(function () { syncRailPin(false); }), POLL_MS);
    }
    if (!W.__dshStatusPadPatched) {
      W.__dshStatusPadPatched = true;
      var syncStatusPad = function (forceH) {
        try {
          var nativeTop = hasNativeTopInset();
          var e2eTop = hasEdgeToEdgeTop();
          var px = '0px';
          if (nativeTop) {
            if (document.documentElement.getAttribute('data-dsh-native-top') !== '1') {
              document.documentElement.setAttribute('data-dsh-native-top', '1');
            }
            if (document.documentElement.hasAttribute('data-dsh-e2e')) {
              document.documentElement.removeAttribute('data-dsh-e2e');
            }
          } else if (e2eTop) {
            if (document.documentElement.getAttribute('data-dsh-e2e') !== '1') {
              document.documentElement.setAttribute('data-dsh-e2e', '1');
            }
            if (document.documentElement.hasAttribute('data-dsh-native-top')) {
              document.documentElement.removeAttribute('data-dsh-native-top');
            }
            px = readSafeTopCss(forceH) + 'px';
          } else {
            var h = readStatusBarHeight(forceH);
            if (h > 0) {
              var base = Math.max(0, Math.ceil(h / (window.devicePixelRatio || 1)));
              px = base + 'px';
            }
          }
          if (document.body) {
            // 真全屏 e2e 与原生外垫模式都不给 body 加 padding-top，确保壁纸铺到 y=0 零黑条
            if (nativeTop || e2eTop) {
              if (document.body.style.paddingTop) document.body.style.removeProperty('padding-top');
            } else if (document.body.style.paddingTop !== px) {
              document.body.style.setProperty('padding-top', px, 'important');
              document.body.style.setProperty('box-sizing', 'border-box', 'important');
            }
          }
          try {
            if (document.documentElement.style.getPropertyValue('--dsh-top-pad') !== px) {
              document.documentElement.style.setProperty('--dsh-top-pad', px);
            }
            if (document.documentElement.style.getPropertyValue('--status-bar-height') !== px) {
              document.documentElement.style.setProperty('--status-bar-height', px);
            }
          } catch (e) { }
          var side = document.querySelector('[class*="sidebarCol"]');
          if (side) {
            if (!nativeTop && !e2eTop && side.style.paddingTop !== px) {
              side.style.setProperty('padding-top', px, 'important');
            }
            var sbPt = parseFloat(getComputedStyle(side).paddingTop || '0') || 0;
            if (!e2eTop && sbPt >= 20) {
              if (document.documentElement.getAttribute('data-dsh-sb-gap') !== '1') {
                document.documentElement.setAttribute('data-dsh-sb-gap', '1');
              }
            } else if (document.documentElement.hasAttribute('data-dsh-sb-gap')) {
              document.documentElement.removeAttribute('data-dsh-sb-gap');
            }
          }
          // 底部统计浮层（「会话统计 / Token 用量」）防漂移打标
          var dialogs = document.querySelectorAll('[role="dialog"]:not([data-shortcut-modal="sidebar"]):not([data-shortcut-modal="settings"]):not([data-dsh-page])');
          for (var di = 0; di < dialogs.length; di++) {
            var dl = dialogs[di];
            var dt = (dl.textContent || '').slice(0, 80);
            if (/会话统计|Token\s*用量|模型用时|缓存命中/.test(dt)) {
              if (dl.getAttribute('data-dsh-stat-pop') !== '1') dl.setAttribute('data-dsh-stat-pop', '1');
            }
          }
          /*
           * 第三方全屏固定浮层（如星海/交互世界插件）顶部按钮自动避让状态栏（绝不触碰无按钮的壁纸层）：
           * - 开启硬安全区（nativeTop=true）时恢复已下移节点，避免双重留白；
           * - 默认全屏壁纸模式（e2eTop=true）下，仅当某全屏 fixed 交互层内确实存在 y < safeTop 的可点按钮时，
           *   将该按钮（或其顶部绝对/固定工具条）顺延下移 safeTop，既保壁纸满屏又保证返回/关闭键一定点得到。
           */
          var safeNum = parseFloat(px) || 0;
          if (!e2eTop || safeNum <= 10) {
            var nudged = document.querySelectorAll('[data-dsh-e2e-nudge="1"]');
            for (var ni = 0; ni < nudged.length; ni++) {
              nudged[ni].style.removeProperty('margin-top');
              nudged[ni].removeAttribute('data-dsh-e2e-nudge');
            }
          } else if (document.body) {
            var vw2 = W.innerWidth || 0, vh2 = W.innerHeight || 0;
            var kids2 = document.body.children;
            for (var oi = 0; oi < kids2.length; oi++) {
              var ov = kids2[oi];
              if (!ov || ov.nodeType !== 1) continue;
              if (ov.id === 'root' || ov.id === 'dsh-rail-btn' || ov.id === 'dsh-page-back-btn'
                  || ov.id === 'dsh-img-lightbox') continue;
              if (ov.querySelector && ov.querySelector('[data-shortcut-modal="settings"],[data-dsh-page],[data-shortcut-modal="sidebar"]')) continue;
              var ocs = getComputedStyle(ov);
              if (ocs.position !== 'fixed' || ocs.pointerEvents === 'none' || ocs.display === 'none') continue;
              var or = ov.getBoundingClientRect ? ov.getBoundingClientRect() : null;
              if (!or || or.top > 6 || or.width < vw2 * 0.82 || or.height < vh2 * 0.65) continue;
              var btns = ov.querySelectorAll('button,[role="button"],a');
              for (var bi2 = 0; bi2 < btns.length; bi2++) {
                var bt = btns[bi2];
                if (!bt || bt.getAttribute('data-dsh-e2e-nudge') === '1') continue;
                var br = bt.getBoundingClientRect ? bt.getBoundingClientRect() : null;
                if (!br || br.width < 12 || br.height < 12) continue;
                if (br.top >= -4 && br.top < safeNum - 2) {
                  var targetEl = bt;
                  var par = bt.parentElement;
                  if (par && par !== ov) {
                    var pcs = getComputedStyle(par);
                    var pr = par.getBoundingClientRect ? par.getBoundingClientRect() : null;
                    if ((pcs.position === 'fixed' || pcs.position === 'absolute')
                        && pr && pr.top >= -4 && pr.top < safeNum && pr.height < 96) {
                      targetEl = par;
                    }
                  }
                  if (targetEl.getAttribute('data-dsh-e2e-nudge') !== '1') {
                    var curMt = parseFloat(getComputedStyle(targetEl).marginTop || '0') || 0;
                    targetEl.style.setProperty('margin-top', Math.round(curMt + safeNum) + 'px', 'important');
                    targetEl.setAttribute('data-dsh-e2e-nudge', '1');
                  }
                }
              }
            }
          }
          // 深色模式下第三方顶栏按钮白底白字对比度兜底（如「人设」「标点」）
          var isDark = false;
          try {
            if (window.DshAndroid && window.DshAndroid.isLightTheme) isDark = !window.DshAndroid.isLightTheme();
          } catch (eDark) { }
          if (isDark) {
            var hBtns = document.querySelectorAll('header button, [class*="titleRow"] button, [class*="headerRow"] button');
            for (var bi = 0; bi < hBtns.length; bi++) {
              var hb = hBtns[bi];
              if (!hb || hb.id === 'dsh-rail-btn' || hb.id === 'dsh-page-back-btn') continue;
              var cs = getComputedStyle(hb);
              var bgm = cs.backgroundColor && cs.backgroundColor.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?/);
              var fgm = cs.color && cs.color.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/);
              if (bgm && fgm) {
                var bga = bgm[4] === undefined ? 1 : parseFloat(bgm[4]);
                var bgl = (Number(bgm[1]) * 299 + Number(bgm[2]) * 587 + Number(bgm[3]) * 114) / 1000;
                var fgl = (Number(fgm[1]) * 299 + Number(fgm[2]) * 587 + Number(fgm[3]) * 114) / 1000;
                if (bga > 0.7 && bgl >= 200 && fgl >= 180) {
                  hb.style.setProperty('color', '#1f2937', 'important');
                }
              }
            }
          }
        } catch (e) { }
      };
      W.__dshSyncStatusPad = syncStatusPad;
      syncStatusPad(true);
      W.addEventListener('resize', function () {
        cachedStatusBarH = -1;
        syncStatusPad(true);
        if (W.__dshSyncRailPin) W.__dshSyncRailPin(true);
      });
      every(guarded(function () { syncStatusPad(false); }), POLL_MS);
    }
    /*
     * 底部触发菜单防跳顶守卫（2026-12-03：修左下角账号菜单偶发弹到屏幕顶部）：
     * 点击屏幕下半区按钮（如侧栏左下角账号头像）后 500ms 内，若浮出菜单被算到了视口顶部（top < 80px），
     * 自动将其锚回触发按钮正上方并约束在视口安全范围内。
     */
    if (!W.__dshBottomMenuGuard) {
      W.__dshBottomMenuGuard = true;
      var lastBottomTrigger = null;
      var fixBottomMenu = function () {
        try {
          if (!lastBottomTrigger || (Date.now() - lastBottomTrigger.at) > 700) return;
          var tr = lastBottomTrigger.rect;
          var vh = W.innerHeight || document.documentElement.clientHeight || 0;
          var vw = W.innerWidth || document.documentElement.clientWidth || 0;
          if (!vh || !vw) return;
          var menus = document.querySelectorAll(
            '[data-radix-popper-content-wrapper],[data-floating-ui-portal] [role="menu"],'
            + 'body > [role="menu"],body > div > [role="menu"]'
          );
          for (var i = 0; i < menus.length; i++) {
            var m = menus[i];
            var r = m.getBoundingClientRect ? m.getBoundingClientRect() : null;
            if (!r || r.width < 40 || r.height < 24 || r.height > vh * 0.6) continue;
            if (r.top < 80 && tr.top > vh * 0.62) {
              var bottomPx = Math.max(8, Math.round(vh - tr.top + 8));
              var leftPx = Math.max(8, Math.min(Math.round(tr.left), Math.round(vw - r.width - 8)));
              m.style.setProperty('position', 'fixed', 'important');
              m.style.setProperty('top', 'auto', 'important');
              m.style.setProperty('bottom', bottomPx + 'px', 'important');
              m.style.setProperty('left', leftPx + 'px', 'important');
              m.style.setProperty('transform', 'none', 'important');
            }
          }
        } catch (e) { }
      };
      document.addEventListener('click', function (ev) {
        try {
          var t = ev && ev.target;
          var btn = t && t.closest ? t.closest('button,[role="button"]') : null;
          if (!btn) return;
          var r = btn.getBoundingClientRect ? btn.getBoundingClientRect() : null;
          var vh = W.innerHeight || document.documentElement.clientHeight || 0;
          if (r && vh > 300 && r.top > vh * 0.62) {
            lastBottomTrigger = { rect: { top: r.top, left: r.left, right: r.right, bottom: r.bottom }, at: Date.now() };
            setTimeout(fixBottomMenu, 16);
            setTimeout(fixBottomMenu, 90);
            setTimeout(fixBottomMenu, 220);
          }
        } catch (e) { }
      }, true);
    }
    patchThemeReport();
    // 侧边栏工作区名改成"用户选的手机文件夹名"（见 patchWorkspaceNames 的注释）
    patchWorkspaceNames();
    // 记下当前会话（插件页一开，这个信息就再也问不出来了，见函数注释）
    rememberCurrentSession();
    /*
     * 平板：把"只剩图标轨道"的侧边栏展开成完整会话列表 —— 大屏上会话列表
     * 本来就该常驻可见，否则用户连"怎么换会话"都找不到。
     * 函数内部自己按宽度判断，窄屏会直接退出（手机上抽屉该是收起的）。
     */
    /*
     * 平板：**不再插手 DSH 自己的侧边栏状态**（2026-10-21 用户要求）。
     *
     * 这里原来调用 patchSidebarExpanded() —— 它会在侧边栏处于"只剩图标轨道"时
     * 去点 DSH 那个 0×0 的「打开侧边栏」按钮（最多点 3 次），硬把它展开。
     * 用户的反馈是"平板上侧边栏两侧的按钮延迟特别高"：我们这一次**替代点击**
     * 和用户自己的点击撞在一起，本质上就是"点了它还要等我们补一下"，手感很差。
     *
     * 平板的大屏布局本来就是 DSH 的原生行为，用户明确说"尽量让平板用原生 UI" ——
     * 所以这一步整个去掉，改成完全不干预：DSH 记住什么状态就是什么状态。
     * 手机侧不受影响（手机走下面的抽屉逻辑，不看这个函数）。
     */

    /*
     * 本机入口（「API Key」/「手机权限」）必须**与屏幕宽度无关**。
     *
     * 用户反馈：**平板用户看不到白名单这些设置**。
     * 原因就在这里 —— 它原先放在下面 `if (!narrow) return;` 之后，
     * 于是 >= 700px 的设备整个补丁在这行就返回了，设置里根本没有这两项，
     * 而 DSH 原生界面里又没有别的入口能进本 App 的设置，等于全丢了。
     *
     * 这两项注入的是"点了打开安卓原生界面"的按钮，跟窄屏布局毫无关系，
     * 所以无条件执行（幂等：已经注入过就直接返回）。
     */
    var dlgAny = settingsDialog();
    if (dlgAny) injectAppSettingsEntry(dlgAny);
    if (W.__dshSyncRailPin) W.__dshSyncRailPin(false);

    /*
     * 下面这些都是手机窄屏专属的布局修补，平板不能套用：
     *   - patchSidebar / patchDrawerAutoClose：平板本来就是常驻侧边栏，没有抽屉
     *   - patchQuestionCard：配套的 CSS 全部限定在 html[data-dsh-mobile="1"] 下
     *   - 设置页的「返回 / 关闭」和 data-dsh-view 单栏切换：平板是双栏，不需要
     */
    if (!narrow) return;

    patchSidebar();
    /*
     * ⚠️ 顺序不能调换：patchSessionRowTwoTap 必须比 patchDrawerAutoClose
     * 更早注册到 document 的捕获阶段 —— 它给"第一次点击"打的
     * __dshConsumed 标记，是给后者读的。
     */
    patchDrawerAutoClose();
    // 点右边那块会话区域 → 收起抽屉回原会话（用户反馈的第一个问题）
    patchWindowTapToCloseRail();
    patchQuestionCard();

    var dlg = settingsDialog();
    if (!dlg) {
      /*
       * 设置已关闭：把视图状态复位回列表态。
       *
       * 否则"在某分类详情里关掉设置、再打开"会直接落在详情页上。
       * 复位放在关闭时做（而不是打开时做），就是为了配合上面那条 CSS ——
       * 弹窗出现的那一刻状态已经是 list，右栏一开始就是隐藏的，不会闪。
       */
      wasOpen = false;
      if (root.getAttribute('data-dsh-view') !== 'list') {
        root.setAttribute('data-dsh-view', 'list');
      }
      return;
    }

    // 兜底：万一状态丢了，也保证是列表态
    if (!root.getAttribute('data-dsh-view')) root.setAttribute('data-dsh-view', 'list');
    wasOpen = true;
    /*
     * 0.2.2（2026-11-05 用户报「这么多返回啥意思」）：设置页交还 DSH 原生之后，
     * 它自己已经有「‹ 设置」返回 + 右上角 ✕，再往里塞「返回 / 关闭」就变成三个返回。
     * 所以**真 0.2.2+（v22real）**下这两个注入跳过；0.2.1-rc.x 与更老内核
     * 走两态版式，仍按原样补（2026-11-26：判据从 v22 换成 v22real，
     * 否则 0.2.1-rc.x 的两态弹窗没有返回/关闭按钮，用户会被困在里面）。
     */
    if (root.getAttribute('data-dsh-v22real') !== '1') {
      injectBackButton(dlg);
      injectCloseButton(dlg);
    }
    // 本机入口不在这里注入 —— 见上面：它对平板同样必要，所以已经无条件注入过了。
  }

  var wasOpen = false;

  // 点分类 → 进详情态（捕获阶段，先于 React 处理）
  document.addEventListener('click', function (e) {
    if (!narrowNow()) return;
    var t = e.target;
    if (!t || !t.closest) return;
    // 我们自己注入的「返回 / 关闭」也在 nav 里，但它们各自有处理器，
    // 别在这里先把状态切成 detail（虽然随后会被改回 list，但没必要来回跳）
    if (t.closest('[data-dsh-back],[data-dsh-close]')) return;
    var cell = t.closest('[role="dialog"] > nav button');
    if (cell) {
      root.setAttribute('data-dsh-view', 'detail');
      setTimeout(apply, 30);
    }
  }, true);

  /**
   * 手机系统「返回键」的分层返回。
   *
   * <p>由 App 侧调用：MainActivity.onBackPressed 会先执行这里，
   * 只有在返回 'false' 时才真的退出界面。
   *
   * <p>【为什么需要它】原来 App 没有接管返回键，于是**按一下就直接退出整个界面** ——
   * 用户看到的就"按返回键直接把 App 关了"，而不是"关掉当前这一层"。
   * 手机上正确的行为是由内到外一层层退：设置详情 → 设置弹窗 → 其它浮层 → 右侧栏 → 左侧抽屉。
   *
   * <p>返回字符串而不是布尔：evaluateJavascript 拿到的是 JSON，
   * 用 'true'/'false' 最省事，也不用担心 undefined。
   */
  W.__dshHandleBack = function () {
    if (W.__tdshSettings6 && W.__tdshSettings6.back()) return 'true';
    try {
      // 1) 设置弹窗里的「分类详情」→ 先退回分类列表
      var dlg = settingsDialog();
      if (dlg && root.getAttribute('data-dsh-view') === 'detail') {
        root.setAttribute('data-dsh-view', 'list');
        apply();
        return 'true';
      }
      // 2) 设置弹窗本身 → 关掉（兼容 0.2.2 原生关闭键与老内核注入的返回键）
      if (dlg) {
        var close = dlg.querySelector('[data-dsh-close]')
          || dlg.querySelector('button[aria-label*="关闭"],button[aria-label*="返回"],button[aria-label*="close" i],button[aria-label*="back" i]');
        if (close) { close.click(); return 'true'; }
        try {
          var escEv = new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true });
          dlg.dispatchEvent(escEv);
          document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
          window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
        } catch (eEsc) { }
        return 'true';
      }
      // 3) 其它模态浮层（图片大图、DSH 自己的对话框）—— 它们普遍认 Escape
      var modal = document.querySelector('[role="dialog"][aria-modal="true"]');
      if (modal) {
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
        return 'true';
      }
      // 3b) DSH 0.3.0 悬浮会话面板（SessionPanel）→ 先关掉面板
      var spanel = document.querySelector('[data-session-panel="overlay"]');
      if (spanel && spanel.getBoundingClientRect && spanel.getBoundingClientRect().width > 20) {
        var spToggle = document.querySelector('header button[aria-expanded="true"][aria-controls*="session-panel"], header button[data-session-panel-toggle][aria-expanded="true"]');
        if (spToggle) { spToggle.click(); return 'true'; }
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
        return 'true';
      }
      /*
       * 4) 右侧栏：**分层退**。
       * 面板里如果开着标签页（终端 / 文件预览），第一次返回应该先关掉那个标签、
       * 回到面板首页 —— 用户反馈现在"按返回直接回到对话界面"，跳了一层，不合理。
       */
      var panel = document.querySelector('[data-sidebar-right-panel][data-sidebar-right-open]');
      if (panel) {
        var tabClose = panel.querySelector('[class*="_tabClose"]');
        if (tabClose) { tabClose.click(); return 'true'; }
        var collapse = document.querySelector('button[aria-label="收起右侧边栏"]')
                || document.querySelector('button[aria-label*="右侧边栏"]')
                || document.querySelector('button[aria-label*="right sidebar" i]');
        if (collapse) { collapse.click(); return 'true'; }
      }
      /*
       * 4b) 第三方全屏 fixed 浮层（如交互世界/星海/自定义面板）系统返回键逃生舱：
       *     即便其顶部按钮被遮挡或找不到入口，按手机返回键也能自动点击其「返回/关闭/退出」或派发 Escape 退出。
       */
      if (document.body) {
        var vwB = W.innerWidth || 0, vhB = W.innerHeight || 0;
        var bKids = document.body.children;
        var topOverlay = null, topZ = -1;
        for (var bk = 0; bk < bKids.length; bk++) {
          var elB = bKids[bk];
          if (!elB || elB.nodeType !== 1) continue;
          if (elB.id === 'root' || elB.id === 'dsh-rail-btn' || elB.id === 'dsh-page-back-btn'
              || elB.id === 'dsh-img-lightbox') continue;
          if (elB.querySelector && elB.querySelector('[data-shortcut-modal="settings"],[data-dsh-page],[data-shortcut-modal="sidebar"]')) continue;
          var csB = getComputedStyle(elB);
          if (csB.position !== 'fixed' || csB.pointerEvents === 'none' || csB.display === 'none' || csB.visibility === 'hidden') continue;
          var rB = elB.getBoundingClientRect ? elB.getBoundingClientRect() : null;
          if (!rB || rB.width < vwB * 0.82 || rB.height < vhB * 0.65) continue;
          var zB = parseInt(csB.zIndex, 10) || 0;
          if (zB >= topZ) { topZ = zB; topOverlay = elB; }
        }
        if (topOverlay) {
          var oBtns = topOverlay.querySelectorAll('button,[role="button"],a');
          for (var ob = 0; ob < oBtns.length; ob++) {
            var obEl = oBtns[ob];
            var obLab = ((obEl.getAttribute('aria-label') || '') + ' '
                + (obEl.getAttribute('title') || '') + ' '
                + (obEl.textContent || '')).trim();
            if (/返回|退出|关闭|离开|close|back|exit|×|✕|✖/i.test(obLab)) {
              var obr = obEl.getBoundingClientRect ? obEl.getBoundingClientRect() : null;
              if (obr && obr.width > 10 && obr.height > 10) {
                obEl.click();
                return 'true';
              }
            }
          }
          window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
          return 'true';
        }
      }
      /*
       * 5) 整页视图（插件页 / Agent 预设 / 自动化等）：它们占的是**中间栏**，
       *    DSH 自己没给返回入口，这里统一退回当前会话（或新会话）。
       */
      var activeFullPage = function () {
        if (W.__dshFindMainFullPage) return W.__dshFindMainFullPage();
        var p = document.querySelector('[data-plugin-panel],[data-slot="main"] > section[class*="page"]');
        if (!p) return null;
        var r = p.getBoundingClientRect ? p.getBoundingClientRect() : null;
        return (r && r.width > 120 && r.height > 120) ? p : null;
      };
      var exitFullPage = function () {
        var fp = activeFullPage();
        if (!fp) return false;
        // 若该页自身带有可见返回/关闭按钮，优先点它
        var nativeBack = fp.querySelector('button[aria-label*="返回"],button[aria-label*="back" i]');
        if (nativeBack) {
          var nbr = nativeBack.getBoundingClientRect ? nativeBack.getBoundingClientRect() : null;
          if (nbr && nbr.width > 12 && nbr.height > 12) { nativeBack.click(); return true; }
        }
        if (W.__dshPluginBackBusy) return true;
        var rowsOf = function () {
          var all = document.querySelectorAll(
            '[data-slot="sidebar"] [role="treeitem"], [class*="sidebarCol"] [role="treeitem"]');
          var out = [];
          for (var n = 0; n < all.length; n++) {
            // 工作区节点带 aria-expanded，不是会话行
            if (!all[n].hasAttribute('aria-expanded')) out.push(all[n]);
          }
          return out;
        };
        var keyOf = function (r) { return r.getAttribute('data-row-key') || ''; };
        var titleOf = function (r) {
          return (r.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 8);
        };
        var last = W.__dshLastSession || null;
        var isTarget = function (r) {
          if (last) {
            if (r === last.row) return true;
            if (last.key && keyOf(r) === last.key) return true;
            if (last.title && titleOf(r) === last.title) return true;
          }
          return r.getAttribute('aria-selected') === 'true';
        };
        var openRail = function () {
          var fr = document.querySelector('[data-dsh-frame]');
          var collapsed = (document.body.getAttribute('data-dsh-rail-hidden') === '1')
              || (fr && fr.hasAttribute('data-sidebar-collapsed'));
          if (collapsed) {
            var b = document.getElementById('dsh-rail-btn');
            if (b) b.click();
          }
        };
        var finish = function () {
          W.__dshHoldDrawer = false;
          W.__dshPluginBackBusy = false;
          if (!activeFullPage()) collapseRail();
        };
        var findHit = function (target) {
          var back = rowsOf();
          for (var q = 0; q < back.length; q++) {
            if (back[q] === target) return back[q];
            if (last && last.key && keyOf(back[q]) === last.key) return back[q];
            if (last && last.title && titleOf(back[q]) === last.title) return back[q];
          }
          return null;
        };
        var clickNewSessionFallback = function () {
          var nb = document.querySelector(
            '[data-slot="sidebar"] button[aria-label*="新会话"],[data-slot="sidebar"] button[aria-label*="新建"],'
            + '[class*="sidebarCol"] button[aria-label*="新会话"],[class*="sidebarCol"] button[aria-label*="新建"]');
          if (nb) { nb.click(); setTimeout(finish, 180); return; }
          var allBtns = document.querySelectorAll('[data-slot="sidebar"] button,[class*="sidebarCol"] button');
          for (var i = 0; i < allBtns.length; i++) {
            if (/新会话|新建对话|new\s*chat/i.test(allBtns[i].textContent || '')) {
              allBtns[i].click();
              setTimeout(finish, 180);
              return;
            }
          }
          W.__dshHoldDrawer = false;
          W.__dshPluginBackBusy = false;
          openRail();
        };
        var start = function () {
          var rows = rowsOf();
          if (!rows.length) { clickNewSessionFallback(); return; }
          var cur = null, other = null;
          for (var n = 0; n < rows.length; n++) { if (isTarget(rows[n])) { cur = rows[n]; break; } }
          if (!cur) cur = rows[0];
          for (var m = 0; m < rows.length; m++) {
            if (rows[m] !== cur) { other = rows[m]; break; }
          }
          if (!cur) { clickNewSessionFallback(); return; }
          var target = cur;
          W.__dshHoldDrawer = true;
          // ① 优先直接点原会话：DSH 0.2.2+ 一步退出整页视图，绝不先切到别的对话
          target.click();
          setTimeout(function () {
            if (!activeFullPage()) {
              finish();
              return;
            }
            // ② 仅老内核（点当前会话为 no-op）才走中转兜底
            if (!other) {
              clickNewSessionFallback();
              return;
            }
            other.click();
            var tries = 0;
            var pollBack = function () {
              tries++;
              if (!activeFullPage() || tries >= 10) {
                var hit = findHit(target);
                if (hit) hit.click();
                setTimeout(finish, 220);
                return;
              }
              setTimeout(pollBack, 60);
            };
            setTimeout(pollBack, 80);
          }, 160);
        };
        var tryStart = function (left) {
          if (!rowsOf().length && left > 0) {
            setTimeout(function () { tryStart(left - 1); }, 250);
            return;
          }
          start();
        };

        W.__dshPluginBackBusy = true;
        if (rowsOf().length) {
          tryStart(0);
        } else {
          openRail();
          tryStart(5);
        }
        return true;
      };
      W.__dshExitFullPage = exitFullPage;
      if (activeFullPage()) {
        exitFullPage();
        return 'true';
      }      // 5) 左侧抽屉
      if (document.body.getAttribute('data-dsh-rail-hidden') !== '1') {
        if (collapseRail()) return 'true';
      }
    } catch (e) {
      // 出错就当"没处理"，让 App 走原来的退出逻辑 —— 绝不能把返回键卡死
    }
    return 'false';
  };

  /*
   * ⚠️ documentElement 可能不存在 —— 页面加载失败时 Chromium 会显示内置错误页
   * （chrome-error://chromewebdata/），在那个文档上 documentElement 是 null，
   * 直接 observe 会抛 "parameter 1 is not of type 'Node'"（用户日志里刷了好几行）。
   *
   * ⚠️ 这里**只包住 observer**，不能用 `if (!…) return;` 提前退出：
   * 那样会把整个 IIFE 剩下的部分一起跳过 —— 包括下面注册的前端自检
   * （bootWatchdog → pluginBootFailed / pageReady，App 的自救和更新日志都靠它）、
   * 给「手机文件」插件用的插入函数，以及最后那次 apply()。
   * 一旦哪种情况下 documentElement 真的还没就绪，代价会是"补丁整个没生效"，
   * 而不是"少一个 observer"。
   */
  if (document.documentElement) {
    new MutationObserver(function (muts) {
      // 仅当有元素增删或非纯文本变动时才同步标 dialog/浮层，避免 AI 流式打字每帧扫整棵 DOM
      var hasElemMut = false;
      for (var i = 0, lim = Math.min(muts.length, 30); i < lim; i++) {
        var m = muts[i];
        if (m.type === 'attributes') { hasElemMut = true; break; }
        if (m.addedNodes && m.addedNodes.length) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            if (m.addedNodes[j].nodeType === 1) { hasElemMut = true; break; }
          }
          if (hasElemMut) break;
        }
        if (m.removedNodes && m.removedNodes.length) {
          for (var k = 0; k < m.removedNodes.length; k++) {
            if (m.removedNodes[k].nodeType === 1) { hasElemMut = true; break; }
          }
          if (hasElemMut) break;
        }
      }
      if (hasElemMut) {
        // 先把"这是设置弹窗"标出来（老 WebView 没有 :has()，全靠这个属性兜底）
        tagSettingsDialogs();
        tagOverlayState();
      }
      scheduleApply();
    }).observe(document.documentElement, {
      childList: true, subtree: true, attributes: true,
      attributeFilter: ['class', 'aria-selected', 'data-sidebar-collapsed', 'data-sidebar-right-open'],
    });
  }
  window.addEventListener('resize', scheduleApply);

  /*
   * 【前端自检：插件把界面卡死时，把消息递回 App】
   *
   * 真机事故：用户装了两个**为 DSH 0.1.x 写的**第三方插件（dsh-speech /
   * dsh-mobile-gateway），它们的客户端声明了 `inject = ["slots", "settingsScope"]`，
   * 而 `settingsScope` 这个服务名在 DSH 0.2 里已经改成 settings / settingsSchema。
   * 服务永远等不到 → 前端**一直 pending** → 整个 GUI 起不来
   * （要么白屏，要么一屏 "Failed to load plugins … waiting for service"）。
   *
   * 而 App 在"服务就绪"之后会把状态栏收起来 —— 用户连「重试」都点不到，
   * 唯一出路是卸载重装（等于把 150MB 容器再下一遍）。
   * 所以这里必须主动上报，让 App 弹自救面板（停用这些插件 / 安全模式）。
   *
   * ⚠️⚠️ 判据只能看 **DSH 自己的启动卡**，绝不能扫整页正文（0.2.8.4 修的事故）：
   * 启动失败的文案（"web boot: 1 entry did not activate / dsh-pet: import failed"）
   * 一旦被用户复制进对话、或被 agent 复述，它就**永久留在了会话正文里**。
   * 以前的写法是 `document.body.innerText` 整页正则 —— 于是每次重启都命中这段
   * 历史消息，App 把好端端的界面判成"插件卡死"：自动停用全部第三方插件 → 重启
   * → 还是命中 → 插件被一个个摘光，界面反而再也进不去（用户反馈的
   * "安全模式又出问题了""插件直接没了，但文件还在"就是这一条）。
   *
   * 启动卡是 `<div data-dsh-boot>`（见 DSH 前端 `_boot_*` 的 boot card），
   * 只有它的正文里出现失败文案才是真的界面起不来。
   *
   * 四条判据（都要求"主界面确实没渲染出来"，正常启动一条都不会触发）：
   *   ① 启动卡自己报了失败 → 立刻上报（连原文一起给，App 从里面抠插件名）；
   *   ② 没有启动卡、正文里却有失败文案 → 兜底上报
   *      （兜的是 DSH 以后改掉 data-dsh-boot 这个属性名的情况）；
   *   ③ 没有启动卡、主界面也一直是空的（25 秒）→ 脚本压根没跑起来
   *      （老 WebView 语法解析失败就是这种）；
   *   ④ 启动卡在、但 60 秒还没往下走 → 卡在加载/等一个不存在的服务。
   */
  /*
   * ══════════ 悬浮球阶段：把「页面在不在干活」报给安卓 ══════════
   *
   * <h3>为什么必须由网页来报（GitHub issue：球永远显示「空闲」）</h3>
   * 安卓那边原来的阶段判据只有两路：dsh 进程的 stdout（实际只有启动日志）
   * 和容器 CPU 采样（等模型吐字时可能测不出增量）。两路都可能"看不见"，
   * 于是球永远停在「空闲」、表情永远不换。
   *
   * 而**网页就是第一现场**：模型吐字是在往消息里追加文本节点，
   * 跑工具是弹出一张工具卡片，报错是插入一段红字 —— 全是 DOM 变化。
   * 所以这里用 MutationObserver 数"动静"，而不是去猜 DSH 的文案：
   * 文案会随版本变，DOM 会变，**但"有东西在变"这件事不会变**。
   *
   * <h3>三条设计约束</h3>
   * <ol>
   *   <li><b>不扫整页</b>：只把"刚刚变化的那段文字"的尾巴留 600 字做分类，
   *       绝不每秒钟 innerText 一遍（那本身就会卡，用户正在抱怨卡顿）；</li>
   *   <li><b>不认死文案</b>：分类用的正则只是"锦上添花"，
   *       认不出来时按「思考中」算 —— 有动静就说明它在干活，这个结论永远成立；</li>
   *   <li><b>打字不算干活</b>：输入框是 contenteditable，用户每敲一个字都会产生
   *       文本变化；不排除掉的话，一打字球就显示"思考中"（假信号）。</li>
   * </ol>
   */
  (function pageStageWatch() {
    var A = W.DshAndroid;
    if (!A || (!A.pageBusy && !A.pageStage)) return;
    var STAGE = { IDLE: 0, BOOT: 1, THINKING: 2, COMPILING: 3, WORKING: 4, DONE: 5, ERROR: 6 };
    /*
     * 两个计数器 —— **不读任何文字**（2026-10-21 改）。
     *
     * 第一版是拿"刚变化的文字"去正则匹配（/出错|失败|编译|执行/…），
     * 结果冷启动时球报了一次「出错了」：因为**历史对话里本来就写着**
     * 「dsh-pet 配置错误：配置加载失败」这类内容，会话一渲染就被当成"当前出错"。
     * 这个坑和"安全模式误判"是同一个：**会话正文永远不能拿来判状态**。
     *
     * 现在只看 DOM 的"动法"，与文案语言无关：
     *   · characterData 在动 → 文字在往消息里流 → 模型在吐字（思考中）
     *   · 只有元素在增删    → 界面块在变但还没出字 → 工具在跑（干活中）
     */
    var charHits = 0;
    var nodeHits = 0;
    /** 最后一次"有动静"的时刻。 */
    var lastSignalAt = 0;
    /** 本轮连续出现真实消息变动的秒数（防止单次弹窗/菜单挂载撑满 4 秒误报思考/完成）。 */
    var signalTicks = 0;
    /** 上一拍是否检测到明确的“停止生成”按钮。 */
    var sawStopBtn = false;
    var lastStage = -2;
    var lastSentAt = 0;
    var lastBusy = -1;
    var lastThinkSent = '';
    var lastThinkAt = 0;
    var obs = null;

    /** 提取页面上最新的思考过程 / 工具动态 / 回复流片段，供原子岛展开实时展示。 */
    function extractThinkingSnippet() {
      try {
        var sels = [
          '[class*="think" i],[class*="reason" i],[data-slot*="think" i],[data-slot*="reason" i],details',
          '[class*="tool" i],[data-slot*="tool" i],[data-tool]',
          'main article,main [class*="message" i],main [class*="markdown" i]'
        ];
        for (var s = 0; s < sels.length; s++) {
          var nodes = document.querySelectorAll(sels[s]);
          for (var i = nodes.length - 1; i >= Math.max(0, nodes.length - 8); i--) {
            var el = nodes[i];
            if (!el || ignoreNode(el)) continue;
            var txt = (el.innerText || el.textContent || '').replace(/\r/g, '').replace(/[ \t]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
            if (txt.length < 6) continue;
            var prefix = s === 0 ? '💭 ' : (s === 1 ? '⚡ ' : '💬 ');
            var tail = txt.length > 320 ? '…' + txt.slice(-318) : txt;
            return prefix + tail;
          }
        }
      } catch (e) { }
      return '';
    }

    function pushThinking(now, force) {
      try {
        if (!A.pageThinking) return;
        var minGap = lowPower ? 2500 : 1200;
        if (!force && (now - lastThinkAt) < minGap) return;
        var sn = extractThinkingSnippet();
        if (!sn || sn === lastThinkSent) return;
        lastThinkSent = sn;
        lastThinkAt = now;
        A.pageThinking(sn);
      } catch (e) { }
    }

    /** 这个节点是不是在非消息区（输入框、启动卡、侧边栏、顶栏、弹窗、命令菜单均不算 AI 在干活）。 */
    function ignoreNode(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        return !!el.closest(
          '[contenteditable="true"],input,textarea,[data-dsh-boot],'
          + '[data-slot="sidebar"],[class*="sidebarCol"],header,[role="dialog"],'
          + '[role="menu"],[role="listbox"],[role="tooltip"],'
          + '[data-radix-popper-content-wrapper],[class*="popover" i],[class*="dropdown" i],'
          + '[class*="composer" i],#dsh-rail-btn'
        );
      } catch (e) { return false; }
    }

    /** 检测 DSH 页面里是否存在明确的“正在生成/停止”控件或流式标记。 */
    function hasGeneratingSignal() {
      try {
        if (document.querySelector(
          'button[aria-label*="停止"],button[aria-label*="Stop"],button[aria-label*="中断"],'
          + '[data-streaming="true"],[data-status="streaming"],[data-status="running"]'
        )) return true;
      } catch (e) { }
      return false;
    }

    try {
      obs = new MutationObserver(function (muts) {
        // 一次最多处理 160 条（低电量模式收紧到 40 条）：流式输出时变更可能几千条，全处理反而拖慢页面
        var n = Math.min(muts.length, lowPower ? 40 : 160);
        var hit = false;
        for (var i = 0; i < n; i++) {
          var m = muts[i];
          try {
            if (ignoreNode(m.target)) continue;
            if (m.type === 'characterData') {
              charHits++;
              hit = true;
            } else if (m.addedNodes && m.addedNodes.length) {
              nodeHits++;
              hit = true;
            }
          } catch (e) { }
        }
        if (hit) lastSignalAt = Date.now();
      });
      obs.observe(document.body || document.documentElement, {
        childList: true, subtree: true, characterData: true
      });
    } catch (e) { obs = null; }

    var tick = every(function () {
      try {
        var now = Date.now();
        var genBtn = hasGeneratingSignal();
        var freshHits = charHits + nodeHits;
        if (freshHits > 0) signalTicks++;
        else if ((now - lastSignalAt) >= 4000) signalTicks = 0;
        // 停止按钮存在，或已观察到持续多拍的真实消息增量（单次菜单弹出只有 1 拍，不触发）
        var domActive = (now - lastSignalAt) < 4000 && (signalTicks >= 2 || charHits >= 4);
        var active = genBtn || domActive;
        if (genBtn) sawStopBtn = true;
        var busyBit = active ? 1 : 0;
        if (busyBit !== lastBusy) {
          lastBusy = busyBit;
          try { if (A.pageBusy) A.pageBusy(busyBit); } catch (e) { }
        }
        if (active) {
          var st = (charHits >= 3) ? STAGE.THINKING
                 : (nodeHits > 0 ? STAGE.WORKING : STAGE.THINKING);
          charHits = 0;
          nodeHits = 0;
          if (st !== lastStage || (now - lastSentAt) > 2000) {
            lastStage = st;
            lastSentAt = now;
            try { if (A.pageStage) A.pageStage(st); } catch (e) { }
          }
          pushThinking(now, false);
        } else if (lastStage !== -2 && lastStage !== STAGE.IDLE && lastStage !== STAGE.DONE) {
          // 只有经历过停止按钮或 >= 3 拍持续输出的任务结束才报 DONE，单次 UI 波动直接回 IDLE
          var sustained = sawStopBtn || signalTicks >= 3;
          var nextSt = sustained ? STAGE.DONE : STAGE.IDLE;
          signalTicks = 0;
          sawStopBtn = false;
          lastStage = nextSt;
          lastSentAt = now;
          charHits = 0;
          nodeHits = 0;
          if (sustained) pushThinking(now, true);
          try { if (A.pageStage) A.pageStage(nextSt); } catch (e) { }
        } else {
          if ((now - lastSignalAt) >= 4000) signalTicks = 0;
          sawStopBtn = false;
          charHits = 0;
          nodeHits = 0;
        }
      } catch (e) { }
    }, 1000);

    try {
      W.addEventListener('pagehide', function () {
        try { if (obs) obs.disconnect(); } catch (e) { }
        try { clearInterval(tick); } catch (e) { }
      });
    } catch (e) { }
  })();

  /*
   * ══════════ 输入法：只在用户点输入框时才弹（2026-10-21 用户要求）══════════
   *
   * <h3>为什么要拦（用户原话）</h3>
   * "我不希望一切换对话就调动输入法弹出来，让用户自己选择，点输入框再弹出来。"
   *
   * <h3>为什么它自己会弹</h3>
   * DSH 的输入框是 {@code contenteditable}，前端在**切换会话 / 新建会话 / 发完消息**
   * 之后都会调一次 `editor.focus()`（桌面端这是对的：光标已经在输入框里，接着打字即可）。
   * 但 Android 上"聚焦可编辑元素"= 系统弹输入法 —— 用户只是翻了一下会话列表，
   * 键盘就自己顶上来，把半屏内容挤走。
   *
   * <h3>第一版错在哪（GitHub issue：键盘一弹就收 / 输入区点不动 / 删除位置错）</h3>
   * 第一版的判据是"最近 1500ms 内有没有手指落在**输入区**上"，不满足就同步 blur()。
   * 于是只要这次聚焦不是"手指正好落在输入框元素上"这一个特例，就会被自己人打回去：
   *   · 点在输入框外面的容器 / 占位区 / 整行 / 图标上（那些节点不在 isComposerNode 的判据里）；
   *   · 输入框由脚本 focus()（插附件、插路径、面板里的按钮）；
   *   · 软键盘打字时 WebView 不一定派发 keydown，时间窗早就过期了。
   * 而 blur() 是**同步**的：WebView 刚请求弹键盘，紧接着自己把焦点撤了 ——
   * 系统侧看到的就是 onRequestShow → onCancelled(PHASE_CLIENT_APPLY_ANIMATION)。
   * 更糟的是 Lexical 的 $getDOMSelection() 因此读不到可用的 DOM selection，
   * 它内存里的 selection 停在 offset 0，之后"光标在中间、删除却从开头删"、
   * "粘贴完光标退回粘贴词前面"都是这一个根因的下游。
   *
   * <h3>现在怎么判（只在"确实是脚本偷偷抢焦点"时才拦）</h3>
   * 按顺序，任一条命中就**放行**：
   *   ① 键盘已经弹着（innerHeight - visualViewport.height &gt; 120）—— 本来就不会再弹；
   *   ② 输入法组词中（compositionstart…compositionend）—— 拦了就会丢字；
   *   ③ 目标是面板 / 弹窗 / 提问卡里的输入框 —— 那本来就该弹；
   *   ④ 我们自己开的窗口（__dshAllowEditorFocus）；
   *   ⑤ 最近 1.2 秒在打字，或最近 900ms 有真实手势（任意位置的 pointerdown/touchstart）。
   * 只有下面两种才撤销（都正好对应"用户没想弹键盘"）：
   *   ⑥ 点的是导航（会话行 / 侧边栏 / 新建会话）之后 1.6 秒内的聚焦 ——
   *      那正是"翻了一下会话列表，键盘自己顶上来"；
   *   ⑦ 完全没有手指参与的纯脚本聚焦。
   *
   * <p>`__dshAllowEditorFocus(ms)` 给自己人留一个明口：插附件/插路径这类
   * **我们主动调 focus** 的场景，先开个窗口再调，免得被自己的守卫打回去。
   */
  (function imeFocusGuard() {
    if (W.__dshImeGuard) return;
    W.__dshImeGuard = true;
    var lastGestureAt = 0;    // 最后一次真实手指动作（任意位置）
    var typingAt = 0;         // 最后一次打字（软键盘不一定派发 keydown，所以也认 input）
    var navAt = 0;            // 最后一次"导航类"点击（会话行 / 侧边栏 / 悬浮鲸鱼键）
    var toolbarSuppressUntil = 0; // 点加号 / 工具栏按钮 / 附件菜单项时的静默输入法窗口
    var allowUntil = 0;       // 我们自己开的窗口（__dshAllowEditorFocus）
    var composing = false;    // 输入法正在组词
    var kicks = 0;            // 我们撤销过多少次（诊断用：W.__dshFocusKicks()）

    /** 这个节点是不是在侧边栏 / 会话列表里（点它属于"导航"，不该顺带弹键盘）。 */
    function isNavNode(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        return !!el.closest('[class*="sidebar" i],[role="treeitem"],[data-slot*="sidebar" i],'
            + '[class*="sessionList" i],[class*="logoRow"],#dsh-rail-btn');
      } catch (e) { return false; }
    }

    /** 面板 / 弹窗 / 提问卡 / 菜单里的输入框 —— 那里的弹键盘是正常的。 */
    function inFloating(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        return !!el.closest('[role="dialog"],[role="alertdialog"],[role="menu"],'
            + '[aria-modal="true"],[data-plugin-panel],[data-sidebar-right-panel],'
            + '[class*="popover" i],[class*="modal" i],[class*="panel" i],[class*="dialog" i]');
      } catch (e) { return false; }
    }

    /** 手指是否直接点在可编辑文本区内部（排除里面的按钮）。 */
    function isEditorTextTarget(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        if (el.closest('button,[role="button"],[role="menuitem"],[role="option"]')) return false;
        if (el.closest('[contenteditable="true"]')) return true;
        var inp = el.closest('textarea,input');
        if (inp) {
          var tp = (inp.getAttribute('type') || '').toLowerCase();
          return tp !== 'file' && tp !== 'button' && tp !== 'submit' && tp !== 'checkbox' && tp !== 'radio';
        }
        return false;
      } catch (e) { return false; }
    }

    /**
     * 通过 DOM 结构定位输入框卡片容器（不依赖混淆后的 CSS 类名，也不依赖屏幕 Y 坐标）：
     * 从节点向上找 1..6 层，找到包含 [contenteditable="true"] 且高度小于屏幕 65% 的最小祖先。
     * 这样在居中的落地页（探索未至之境）和底部对话栏里都能 100% 命中。
     */
    function findComposerContainer(el) {
      try {
        var cur = el && (el.nodeType === 1 ? el : el.parentElement);
        var maxH = Math.max(420, (W.innerHeight || 900) * 0.65);
        for (var d = 0; d < 7 && cur && cur !== document.body && cur !== document.documentElement; d++) {
          if (cur.id === 'root' || cur.tagName === 'MAIN') break;
          if (cur.querySelector && cur.querySelector('[contenteditable="true"]')) {
            var r = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
            if (r && r.height > 30 && r.height < maxH) return cur;
          }
          cur = cur.parentElement;
        }
      } catch (e) { }
      return null;
    }

    /** 手指点的是不是发送 / 停止按钮（键盘弹起时绝不能拦截或提前收键盘）。 */
    function isSendButton(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        var btn = el.closest('button,[role="button"]');
        if (!btn) return false;
        var label = ((btn.getAttribute('aria-label') || '') + ' '
            + (btn.getAttribute('title') || '') + ' '
            + (btn.textContent || '')).trim();
        if (/发送|提交|send|submit|停止|stop|中断|abort/i.test(label)) return true;
        var tp = (btn.getAttribute('type') || '').toLowerCase();
        if (tp === 'submit') return true;
        // 显式排除加号 / 附件 / 指令 / 模型 / 权限 / 模式等按钮，避免误判为发送键
        if (/添加|附件|指令|文件|模型|权限|模式|工作区|attach|command|model|permission|mode|workspace|^\+$/i.test(label)) {
          return false;
        }
        // 兜底：输入卡片最右侧的图标发送键（不依赖混淆 CSS 类名）
        var comp = findComposerContainer(btn) || btn.closest('[class*="composer" i],[class*="input" i],form,footer');
        if (comp && btn.querySelector && btn.querySelector('svg')) {
          var r = btn.getBoundingClientRect ? btn.getBoundingClientRect() : null;
          var cr = comp.getBoundingClientRect ? comp.getBoundingClientRect() : null;
          if (r && cr && r.width > 12 && r.width <= 72 && cr.width > 160 && (cr.right - r.right) < 48) {
            return true;
          }
        }
        return false;
      } catch (e) { return false; }
    }

    /**
     * 手指点的是不是输入区工具栏按钮（如加号 `+`、权限、模型、模式）或 `/` 菜单项（如「文件 file」）。
     * DSH 点 `+` 会自动给 contenteditable 聚焦并展开菜单，若不抑制输入法，
     * 安卓软键盘会瞬间弹起把输入框和选择框一起顶飞。
     * 注意：显式排除发送/停止按钮！
     */
    function isComposerActionTarget(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return false;
        if (isEditorTextTarget(el)) return false;
        if (isSendButton(el)) return false;
        if (el.closest('[role="menu"],[role="listbox"],[role="menuitem"],[role="option"],'
            + '[data-radix-popper-content-wrapper],[data-floating-ui-portal],'
            + '[class*="popover" i],[class*="dropdown" i],[class*="menu" i]')) {
          return true;
        }
        var btn = el.closest('button,[role="button"],label');
        if (!btn) return false;
        var label = ((btn.getAttribute('aria-label') || '') + ' '
            + (btn.getAttribute('title') || '') + ' '
            + (btn.textContent || '')).trim();
        if (/添加文件|调用指令|添加附件|附件|指令|权限|模型|模式|attach|command|^\+$/i.test(label)) {
          return true;
        }
        if (findComposerContainer(btn)) return true;
        if (btn.closest('[class*="composer" i],[class*="input" i],form,footer')) return true;
        var r = btn.getBoundingClientRect ? btn.getBoundingClientRect() : null;
        if (r && r.bottom > (W.innerHeight || 0) - 240) return true;
        return false;
      } catch (e) { return false; }
    }

    /** 软键盘是否已经弹出来（优先读原生 WindowInsets 状态，彻底避免 WebView 随键盘缩放导致的误判）。 */
    function keyboardVisible() {
      try {
        if (W.DshAndroid && typeof W.DshAndroid.isKeyboardVisible === 'function') {
          if (W.DshAndroid.isKeyboardVisible()) return true;
        }
        var vv = W.visualViewport;
        if (!vv) return false;
        return (W.innerHeight - vv.height) > 120;
      } catch (e) { return false; }
    }

    /**
     * 临时把主编辑器设为 inputmode="none"：
     * 让 DSH 的 `+` 菜单能够正常聚焦、插入 `/` 并展开菜单，同时彻底阻止安卓弹出软键盘，
     * 输入框纹丝不动。用户真正点击文本输入区时再立刻恢复。
     */
    function suppressComposerIme(targetEl) {
      try {
        var list = targetEl ? [targetEl] : document.querySelectorAll('[contenteditable="true"]');
        for (var i = 0; i < list.length; i++) {
          var ed = list[i];
          if (!ed || inFloating(ed)) continue;
          if (ed.getAttribute('data-dsh-ime-suppressed') !== '1') {
            var orig = ed.getAttribute('inputmode');
            ed.setAttribute('data-dsh-orig-im', orig == null ? '' : orig);
            ed.setAttribute('data-dsh-ime-suppressed', '1');
          }
          // 即使 React 重渲染抹掉了 inputmode，也再次写回 none
          if (ed.getAttribute('inputmode') !== 'none') {
            ed.setAttribute('inputmode', 'none');
          }
        }
      } catch (e) { }
    }

    function restoreComposerIme(targetEl) {
      var restored = false;
      try {
        var list = targetEl ? [targetEl] : document.querySelectorAll('[contenteditable="true"][data-dsh-ime-suppressed="1"]');
        for (var i = 0; i < list.length; i++) {
          var ed = list[i];
          if (!ed || ed.getAttribute('data-dsh-ime-suppressed') !== '1') continue;
          var orig = ed.getAttribute('data-dsh-orig-im');
          if (orig) ed.setAttribute('inputmode', orig);
          else ed.removeAttribute('inputmode');
          ed.removeAttribute('data-dsh-orig-im');
          ed.removeAttribute('data-dsh-ime-suppressed');
          restored = true;
        }
      } catch (e) { }
      return restored;
    }

    function hideNativeIme() {
      try {
        if (W.DshAndroid && W.DshAndroid.hideSoftKeyboard) {
          W.DshAndroid.hideSoftKeyboard();
        }
      } catch (e) { }
    }

    function suppressNativeIme(ms) {
      try {
        if (W.DshAndroid && W.DshAndroid.suppressSoftKeyboard) {
          W.DshAndroid.suppressSoftKeyboard(ms || 2200);
        } else {
          hideNativeIme();
        }
      } catch (e) { }
    }

    function allowNativeIme() {
      try {
        if (W.DshAndroid && W.DshAndroid.allowSoftKeyboard) {
          W.DshAndroid.allowSoftKeyboard();
        }
      } catch (e) { }
    }

    var pendingHideAfterAction = false;
    var pendingSendTap = null;
    var lastSendClickAt = 0;

    function resolveSendButton(node) {
      try {
        var el = node && (node.nodeType === 1 ? node : node.parentElement);
        if (!el || !el.closest) return null;
        var btn = el.closest('button,[role="button"]');
        return (btn && isSendButton(btn)) ? btn : null;
      } catch (e) { return null; }
    }

    function markGesture(ev) {
      try {
        var now = Date.now();
        if (ev && (ev.type === 'keydown' || ev.type === 'input')) { typingAt = now; return; }
        lastGestureAt = now;
        var t = ev && ev.target;
        if (isNavNode(t)) navAt = now;
        if (isEditorTextTarget(t)) {
          // 用户主动点击输入框文本区：立即解除原生静默并恢复输入法，确保一次点开键盘
          toolbarSuppressUntil = 0;
          pendingHideAfterAction = false;
          allowNativeIme();
          var ed = t && t.closest ? t.closest('[contenteditable="true"]') : null;
          var wasSuppressed = restoreComposerIme(ed);
          if (wasSuppressed && ed && document.activeElement === ed) {
            // 编辑器此前在 inputmode="none" / InputConnection=null 下已获焦：轻刷一次焦点拉起输入法
            setTimeout(function () {
              try {
                if (W.__dshAllowEditorFocus) W.__dshAllowEditorFocus(1200);
                ed.blur();
                ed.focus();
              } catch (e2) { }
            }, 0);
          }
          return;
        }
        var sendBtn = resolveSendButton(t);
        if (sendBtn) {
          /*
           * 键盘弹出时单次点按发送键直发（2026-12-11 修复 Android 14~17 / vivo 点发送要按两次）：
           * 在 touchstart / pointerdown / mousedown 阶段立即阻止焦点移出编辑器，防止键盘先收起把发送键抽走；
           * 并记录按压坐标，抬手时若 60ms 内原生 click 仍被视口抖动吞掉，则安全补发一次 btn.click()。
           */
          toolbarSuppressUntil = 0;
          pendingHideAfterAction = false;
          if (keyboardVisible()) {
            try { if (ev && ev.cancelable) ev.preventDefault(); } catch (ePrev) { }
            if (ev && (ev.type === 'touchstart' || ev.type === 'pointerdown')) {
              var pt = (ev.touches && ev.touches[0]) ? ev.touches[0] : ev;
              pendingSendTap = {
                btn: sendBtn,
                x: pt ? (pt.clientX || 0) : 0,
                y: pt ? (pt.clientY || 0) : 0,
                at: now
              };
            }
          }
          return;
        }
        if (isComposerActionTarget(t)) {
          // 点击 `+` / 权限 / 模型 / 菜单项时禁止拉起软键盘，但保留编辑器焦点以便菜单正常展开
          if (!keyboardVisible()) composing = false;
          toolbarSuppressUntil = now + 3000;
          suppressComposerIme(null);
          if (!keyboardVisible()) {
            // 键盘原本没开：立即挂原生静默窗口，彻底阻断 Chromium 异步弹键盘把选择框顶飞
            suppressNativeIme(3000);
          } else {
            // 键盘原本开着：绝不在 pointerdown 立刻收键盘（否则按钮会下移导致点不到），等 click 落地后再收起并静默
            pendingHideAfterAction = true;
            if (ev && ev.type === 'mousedown') ev.preventDefault();
          }
        }
      } catch (e) { }
    }
    ['pointerdown', 'touchstart', 'mousedown', 'keydown', 'input'].forEach(function (t) {
      try { document.addEventListener(t, markGesture, true); } catch (e) { }
    });
    function onSendRelease(ev) {
      try {
        var tap = pendingSendTap;
        if (!tap) return;
        pendingSendTap = null;
        if ((Date.now() - tap.at) > 900) return;
        var pt = (ev.changedTouches && ev.changedTouches[0]) ? ev.changedTouches[0] : ev;
        if (pt) {
          var dx = (pt.clientX || 0) - tap.x;
          var dy = (pt.clientY || 0) - tap.y;
          if (Math.abs(dx) > 16 || Math.abs(dy) > 16) return;
        }
        var btn = tap.btn;
        var downAt = tap.at;
        setTimeout(function () {
          try {
            if (lastSendClickAt >= downAt) return; // 原生 click 已触发，绝不重复发送
            if (!btn || !btn.isConnected || btn.disabled) return;
            lastSendClickAt = Date.now();
            btn.click();
          } catch (e2) { }
        }, 55);
      } catch (e) { }
    }
    ['pointerup', 'touchend'].forEach(function (t) {
      try { document.addEventListener(t, onSendRelease, true); } catch (e) { }
    });
    try {
      document.addEventListener('click', function (ev) {
        var t = ev && ev.target;
        if (resolveSendButton(t)) {
          lastSendClickAt = Date.now();
          pendingSendTap = null;
          return;
        }
        if (!pendingHideAfterAction) return;
        pendingHideAfterAction = false;
        if (isComposerActionTarget(t) && !isSendButton(t)) {
          toolbarSuppressUntil = Date.now() + 3000;
          suppressComposerIme(null);
          setTimeout(function () { suppressNativeIme(3000); }, 20);
        }
      }, true);
    } catch (e) { }
    /*
     * ── 左半屏右滑呼出对话历史抽屉 + 抽屉内左滑关闭（2026-12-11 用户要求）──
     * 1) 起点在屏幕左半边（18px ~ 55% 屏宽，主动避开系统最边缘 0~18px 侧滑返回手势区）；
     * 2) 自动避开代码块/表格等横向可滚动区域、输入框与正在划选的文字，避免误触；
     * 3) 向右滑 >= 52px 且横向位移 > 纵向 1.85 倍时直接拉出对话历史抽屉（等同点左上角鲸鱼按钮）；
     * 4) 抽屉展开时向左滑 >= 56px 顺手收起抽屉。
     */
    if (!W.__dshSwipeDrawerBound) {
      W.__dshSwipeDrawerBound = true;
      var sw = null;
      var inHorizScroll = function (node) {
        var cur = node && (node.nodeType === 1 ? node : node.parentElement);
        for (var d = 0; d < 8 && cur && cur !== document.body; d++) {
          if (cur.tagName === 'PRE' || cur.tagName === 'TABLE'
              || (cur.matches && cur.matches('[class*="_navList"],[role="tablist"],[contenteditable="true"],input,textarea'))) {
            return true;
          }
          if (cur.scrollWidth > cur.clientWidth + 8) {
            var ox = getComputedStyle(cur).overflowX;
            if (ox === 'auto' || ox === 'scroll') return true;
          }
          cur = cur.parentElement;
        }
        return false;
      };
      document.addEventListener('touchstart', function (ev) {
        try {
          if (root.getAttribute('data-dsh-mobile') !== '1') return;
          if (!ev.touches || ev.touches.length !== 1) return;
          var t0 = ev.touches[0];
          var vwS = W.innerWidth || document.documentElement.clientWidth || 360;
          var drawerOpenNow = !!(document.body && document.body.getAttribute('data-dsh-drawer-open') === '1');
          var dialogOpenNow = !!(document.body && document.body.getAttribute('data-dsh-dialog-open') === '1');
          if (dialogOpenNow) return;
          if (!drawerOpenNow) {
            // 左半屏起滑呼出抽屉（避开最左 0~18px 系统返回边缘）
            if (t0.clientX < 18 || t0.clientX > Math.max(180, vwS * 0.55)) return;
            if (inHorizScroll(ev.target)) return;
            var selStr = W.getSelection ? String(W.getSelection()) : '';
            if (selStr && selStr.length > 0) return;
            sw = { mode: 'open', x: t0.clientX, y: t0.clientY, at: Date.now() };
          } else {
            sw = { mode: 'close', x: t0.clientX, y: t0.clientY, at: Date.now() };
          }
        } catch (e) { }
      }, { passive: true, capture: true });
      document.addEventListener('touchend', function (ev) {
        try {
          if (!sw) return;
          var s = sw;
          sw = null;
          if ((Date.now() - s.at) > 550) return;
          var t1 = ev.changedTouches && ev.changedTouches[0];
          if (!t1) return;
          var dx = t1.clientX - s.x;
          var dy = Math.abs(t1.clientY - s.y);
          if (s.mode === 'open') {
            var selEnd = W.getSelection ? String(W.getSelection()) : '';
            if (selEnd && selEnd.length > 0) return;
            if (dx >= 52 && dx > dy * 1.85) {
              var rb = document.getElementById('dsh-rail-btn');
              if (rb) rb.click();
            }
          } else if (s.mode === 'close') {
            if (dx <= -56 && Math.abs(dx) > dy * 1.85) {
              if (W.__dshHandleBack) W.__dshHandleBack();
            }
          }
        } catch (e) { }
      }, { passive: true, capture: true });
    }
    try {
      document.addEventListener('focusout', function (ev) {
        composing = false;
        var el = ev && ev.target;
        if (el && el.isContentEditable) {
          setTimeout(function () {
            if (Date.now() >= toolbarSuppressUntil) restoreComposerIme(el);
          }, 80);
        }
      }, true);
    } catch (e) { }
    /*
     * 组词期间那一下失焦，输入法会把正在拼的字整段丢掉 —— 用户看到的是"打着打着没了"。
     * 这两个事件在 document 上冒泡，捕获阶段接住最稳。
     */
    try { document.addEventListener('compositionstart', function () { composing = true; }, true); } catch (e) { }
    try { document.addEventListener('compositionend', function () { composing = false; }, true); } catch (e) { }

    /** 给自家代码开一个"允许聚焦"的窗口（毫秒）。 */
    W.__dshAllowEditorFocus = function (ms) {
      allowUntil = Date.now() + (ms || 2000);
    };

    /** 诊断：被撤销了多少次、最后一次是因为什么。 */
    W.__dshFocusKicks = function () { return kicks; };

    /** 撤销一次聚焦（唯一真正会动焦点的地方）。 */
    function kick(el, now, why) {
      try {
        el.blur();
        kicks++;
        W.__dshLastFocusKickAt = now;
        W.__dshLastFocusKickWhy = why;
      } catch (e) { }
    }

    try {
      document.addEventListener('focusin', function (ev) {
        var el = ev.target;
        if (!el || !el.isContentEditable) return;
        var now = Date.now();
        if (now < toolbarSuppressUntil && !inFloating(el)) {
          // 由 `+` / 工具栏按钮引发的聚焦：保持焦点不关菜单，但锁定 inputmode="none" 并压住原生软键盘
          suppressComposerIme(el);
          suppressNativeIme(2200);
          setTimeout(function () {
            if (Date.now() < toolbarSuppressUntil) suppressComposerIme(el);
          }, 40);
          return;
        }
        if (keyboardVisible()) return;                 // ① 键盘已经弹着，拦它只会丢字
        if (composing) return;                         // ② 组词中
        if (inFloating(el)) return;                    // ③ 弹窗 / 面板 / 提问卡
        if (now < allowUntil) return;                  // ④ 我们自己开的窗口
        if (W.__dshAllowVoiceFocusUntil && now < W.__dshAllowVoiceFocusUntil) return; // ④b 悬浮语音指令注入
        if (now - typingAt < 1200) return;             // ⑤ 正在打字
        if (now - navAt < 1600) { kick(el, now, 'nav'); return; }      // ⑥ 翻会话后的脚本聚焦
        if (now - lastGestureAt < 900) return;         // ⑤ 刚有真实手势 —— 用户要的
        kick(el, now, 'script');                       // ⑦ 纯脚本聚焦（挂载/发完消息）
      }, true);
    } catch (e) { }
  })();

  (function bootWatchdog() {
    if (W.__dshBootReported) return;
    var t0 = Date.now();
    var FAIL = /Failed to load plugins|did not activate|waiting for service/i;

    function bootCard() {
      try { return document.querySelector('[data-dsh-boot]'); } catch (e) { return null; }
    }
    function textOf(el) {
      try { return (el && el.innerText) || ''; } catch (e) { return ''; }
    }
    /** 主界面正文 = #root 的文本**减去启动卡那一份**（启动卡在 #root 里面）。 */
    function appText() {
      var t = textOf(document.getElementById('root') || document.body);
      var ct = textOf(bootCard());
      if (ct) t = t.split(ct).join(' ');
      return t;
    }
    function report(text) {
      if (W.__dshBootReported) return;
      W.__dshBootReported = true;
      try {
        if (W.DshAndroid && W.DshAndroid.pluginBootFailed) {
          W.DshAndroid.pluginBootFailed(String(text || ''));
        }
      } catch (e) { /* 桥不可用就算了，别把页面搞崩 */ }
    }
    function tick() {
      if (W.__dshBootReported) return;
      /*
       * 先确认"这确实是 DSH 的页面"：DSH 的 index.html 一定有 <div id="root">。
       * 容器没起来 / 地址连不上时，WebView 显示的是一张 **Chromium 错误页**
       * （chrome-error://chromewebdata/，没有 #root）—— 那种页面上判"界面没渲染出来"
       * 会把责任推给插件，进而把用户的第三方插件全停掉，而真正的原因只是容器在重启。
       * 这种页面交给 App 的心跳去重载（见 MainActivity.heartbeatCheck），这里什么都不做。
       */
      var rootEl = null;
      try { rootEl = document.getElementById('root'); } catch (e) { rootEl = null; }
      if (!rootEl) { setTimeout(tick, 1200); return; }

      var card = bootCard();
      var cardText = textOf(card);

      // ① 启动卡自己说失败了 —— 唯一可信的"界面没起来"
      if (cardText && FAIL.test(cardText)) {
        report(cardText);
        return;
      }
      var waited = Date.now() - t0;
      if (waited > 25000) {
        var appLen = appText().replace(/\s+/g, '').length;
        if (appLen >= 12) {
          W.__dshBootReported = true;
          // 界面正常 → 告诉 App 把"连续启动失败"计数清零（见 MainActivity.pageReady）
          try { if (W.DshAndroid && W.DshAndroid.pageReady) W.DshAndroid.pageReady(); } catch (e) { }
          return;
        }
        var loaded = true;
        try { loaded = document.readyState === 'complete'; } catch (e) { loaded = true; }
        if (!card) {
          // ② 没有启动卡，正文里却有失败文案 —— 兜底（DSH 可能改了属性名）
          var bodyText = textOf(document.body);
          if (FAIL.test(bodyText)) { report(bodyText); return; }
          // ③ 没有启动卡、正文也是空的：脚本压根没跑起来（老 WebView 解析失败就是这种）。
          //    等页面加载完再判 —— 慢机器上 600KB 的前端要跑一会儿，不能刚数到 25 秒
          //    就把用户的插件全停掉；最多等到 60 秒。
          if (loaded || waited > 60000) {
            report('(空白页面：主界面 25 秒内没有渲染出来)');
            return;
          }
        } else if (waited > 60000) {
          // ④ 启动卡在，但一直没往下走（转圈 / 等一个不存在的服务）
          report('(界面 60 秒没有渲染出来，启动卡仍停在「'
            + cardText.replace(/\s+/g, ' ').slice(0, 80) + '」)');
          return;
        }
      }
      setTimeout(tick, 1200);
    }
    setTimeout(tick, 1500);
  })();

  /*
   * 【给「手机文件」插件用的插入函数】
   *
   * 插件（plugin/dsh-phone-files）自己不去碰输入框 —— 因为 DSH 的编辑器是
   * React **受控的 contenteditable**：
   *   · 直接改 textContent / innerText，React 收不到变化，一提交就被覆盖；
   *   · 必须走 `execCommand('insertText')`，它会产生 input 事件，React 才知道值变了。
   * 这套经验在这个文件里（顺手也在这里处理"先补一个换行"），插件只管调用。
   *
   * @param paths 绝对路径数组（App 侧列目录给的，形如 /sdcard/DCIM/a.jpg）
   * @return 成功 true；找不到输入框或桥不可用返回 false（插件会退化成"复制到剪贴板"）
   */
  W.__dshPhoneFilesInsert = function (paths) {
    try {
      if (!paths || !paths.length) return false;
      var box = document.querySelector('[contenteditable="true"]');
      if (!box) return false;
      /*
       * 先给自己开一个"允许聚焦"的窗口：下面这次 focus() 是**我们主动**调的，
       * 会被 imeFocusGuard 当成脚本抢焦点而 blur 掉（那样 execCommand 落不到地方）。
       */
      try { if (W.__dshAllowEditorFocus) W.__dshAllowEditorFocus(3000); } catch (e) { }
      box.focus();
      var text = (box.innerText && box.innerText.trim() ? "\n" : "") + paths.join("\n");
      var ok = false;
      try { ok = document.execCommand('insertText', false, text); } catch (e) { ok = false; }
      if (!ok) {
        // 退路：合成一个粘贴事件（有的 WebView 上 execCommand 返回 false 但其实已经生效）
        try {
          var dt = new DataTransfer();
          dt.setData('text/plain', text);
          box.dispatchEvent(new ClipboardEvent('paste', {
            clipboardData: dt, bubbles: true, cancelable: true,
          }));
          ok = true;
        } catch (e2) { ok = false; }
      }
      return !!ok;
    } catch (e) {
      return false;
    }
  };

  /*
   * 【账号登录白屏】—— DSH 0.2.1 的登录会先 window.open('about:blank','_blank')
   * 预开一个标签页，拿到授权地址后再 popup.location.replace(url)。
   *
   * WebView 不支持多窗口：window.open 会把 about:blank **在同一个窗口里**打开，
   * 于是整个 DSH 界面当场换成一张白纸（2026-10-27 真机复现：点「登录」后
   * location.href = about:blank、body 文本长度 0，只能杀后台）。
   *
   * 处理：拦下 window.open，先给一个"假窗口"对象 —— replace / assign / href
   * 都转成**用系统浏览器打开**。登录在浏览器里完成，DSH 那边本来就在轮询状态，
   * 登录成功后它自己会把状态翻过来、并把假窗口 close 掉。
   * 界面原地不动，也不需要为了一个弹窗再养第二个 WebView。
   */
  function patchWindowOpen() {
    if (W.__dshOpenGuard) return;
    W.__dshOpenGuard = true;
    var rawOpen = W.open;
    var LOCAL = /^https?:\/\/(?:127\.0\.0\.1|localhost|\[::1\])(?::\d+)?(?:\/|$)/i;

    /** 把外部地址交给系统浏览器（本机地址不走这里，那是 DSH 自己的页面）。 */
    function outside(u) {
      u = String(u == null ? '' : u);
      if (!/^https?:/i.test(u)) return;
      try {
        if (W.DshAndroid && W.DshAndroid.openUrl) { W.DshAndroid.openUrl(u); return; }
      } catch (e) { /* 桥不可用就退回下面的导航拦截 */ }
      try { W.location.href = u; } catch (e2) { }
    }

    /** 冒充 window.open 的返回值：只要能被安全地"导航"和"关闭"就够了。 */
    function fakeWindow() {
      var closed = false;
      var loc = {
        get href() { return 'about:blank'; },
        set href(u) { if (!closed) outside(u); },
        assign: function (u) { if (!closed) outside(u); },
        replace: function (u) { if (!closed) outside(u); },
        reload: function () { }
      };
      var fw = {
        closed: false, opener: null, name: '', document: null, location: loc,
        focus: function () { }, blur: function () { }, postMessage: function () { },
        close: function () { closed = true; fw.closed = true; }
      };
      try {
        Object.defineProperty(fw, 'location', {
          configurable: true,
          get: function () { return closed ? null : loc; },
          set: function (u) { if (!closed) outside(u); }
        });
      } catch (e) { /* 退化成普通属性也够用 */ }
      return fw;
    }

    W.open = function (url, name, features) {
      var u = (url === undefined || url === null) ? '' : String(url);
      // 空 / about:blank = "先开个空白页，等会儿再导航"，绝不能让它落到本窗口
      if (!u || /^about:blank/i.test(u)) return fakeWindow();
      // 外部地址（平台登录页、意见反馈表单）：系统浏览器打开，界面留在原地
      if (/^https?:/i.test(u) && !LOCAL.test(u)) { outside(u); return fakeWindow(); }
      // 其它（DSH 自己的地址、blob:、data:）保持原样
      return rawOpen ? rawOpen.call(W, url, name, features) : null;
    };
  }

  /*
   * 【退格键删附件】
   *
   * 用户反馈（群里的 bug 统计）：**在输入框插入图片后删不掉**。
   * 真机复现（0.3.2，vivo / Android 16）：
   *   · 用「+ → 文件」插一张图 → 输入框里出现缩略图卡片（带一个 ✕）；
   *   · **点 ✕ 能删**；但按退格键（输入框里已经没有文字）**毫无反应**。
   *
   * 原因不是 bug 而是 DSH 的结构：附件卡片**不在** contenteditable 里，
   * 它是编辑器外面的兄弟节点（实测 DOM：
   *   div.JVDQca_item > div._54WpYG_imageItem > button._54WpYG_thumbnail + button._54WpYG_remove
   * 而 remove 按钮的 aria-label 是「移除图片 xxx.gif」）——
   * 光标在编辑器里按退格，永远碰不到外面那颗卡片。
   *
   * 所以在我们的补丁层补上这个行为：**当输入框已经空了、又有附件时，退格 = 删最后一个附件**。
   * 为什么敢拦退格：
   *   · 只有「编辑器可见文本为空」且「确实找到附件」两个条件同时成立才动手，
   *     有字的时候一个字节都不碰（不影响正常删字）；
   *   · 附件按钮就在编辑器的祖先节点范围内，作用域是"离编辑器最近的那个含附件的容器"，
   *     不会误删别处（比如右侧栏预览面板）的按钮。
   */
  function patchComposerBackspace() {
    if (W.__dshBackspacePatch) return;
    W.__dshBackspacePatch = true;
    document.addEventListener('keydown', function (ev) {
      if (ev.key !== 'Backspace' && ev.keyCode !== 8) return;
      if (ev.shiftKey || ev.ctrlKey || ev.metaKey || ev.altKey) return;
      var t = ev.target;
      if (!t || !t.closest) return;
      var box = t.closest('[contenteditable="true"]');
      if (!box) return;

      // 有字时照旧删字：只用可见文本判断（零宽空格要排掉，Lexical 会塞）
      var text = (box.innerText || '').replace(/\u200b/g, '').trim();
      if (text) return;

      var btn = lastAttachmentRemove(box);
      if (!btn) return;
      ev.preventDefault();
      ev.stopImmediatePropagation();
      try { btn.click(); } catch (e) { /* 点不动就算了，别把输入卡住 */ }
    }, true);
  }

  /** 离编辑器最近的那个"含附件"的祖先容器里，最后一个可见的移除按钮。 */
  function lastAttachmentRemove(box) {
    var scope = box;
    var SEL = 'button[aria-label^="移除"],button[aria-label*="移除附件"]';
    for (var i = 0; i < 8 && scope; i++) {
      if (scope.querySelector && scope.querySelector(SEL)) break;
      scope = scope.parentElement;
    }
    if (!scope || !scope.querySelector) return null;
    var list = scope.querySelectorAll(SEL);
    var last = null;
    for (var j = 0; j < list.length; j++) {
      var r = list[j].getBoundingClientRect();
      if (r.width > 1 && r.height > 1) last = list[j];   // 按文档顺序取最后一个（= 最后插入的那个）
    }
    return last;
  }

  /*
   * 【拍照入口】"+ → 文件"菜单里，在「文件」旁边加一项「拍照」。
   *
   * 做法：点输入框的「添加文件或调用指令」按钮后"武装"8 秒，期间 MutationObserver 一看到
   * 菜单里有 role=menuitem 且文字是「文件」的项，就克隆它（样式照搬）、改字、换相机图标，插在它后面；
   * 同一个菜单里已经有就不再插。点击后创建 input[type=file][accept=image/*][capture=environment]，
   * 原生侧 onShowFileChooser 看到 capture 会直接拉起系统相机。拿到照片后：
   *   找页面里已有的 input[type=file] → DataTransfer 塞 files → 派发 input/change，
   *   找不到就退回点原来的「文件」项（走原有文件选择）。
   * 克隆出来的节点没有 React 的处理器，所以点击由我们自己的监听负责。
   */
  (function dshCameraMenuItem() {
    if (W.__dshCameraMenuPatch) return;
    W.__dshCameraMenuPatch = true;
    var armedUntil = 0;
    var CAM_SVG = "<svg viewBox='0 0 24 24' width='16' height='16' fill='none' stroke='currentColor' stroke-width='2' stroke-linecap='round' stroke-linejoin='round' aria-hidden='true'><path d='M4 8h3l2-2h6l2 2h3v11H4z'/><circle cx='12' cy='13' r='3.5'/></svg>";

    function textOf(el) { return (el.textContent || '').replace(/\s+/g, ''); }

    function closeMenu() {
      try {
        var tgt = document.activeElement || document.body;
        tgt.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
      } catch (e) { }
    }

    /** 页面里已有的文件 input（排除我们自己建的）；优先接受图片/不限类型的。 */
    function pickTargetInput() {
      var list = document.querySelectorAll('input[type=file]');
      var fallback = null;
      for (var i = 0; i < list.length; i++) {
        var el = list[i];
        if (el.getAttribute('data-dsh-cam')) continue;
        var acc = (el.getAttribute('accept') || '').toLowerCase();
        if (!acc || acc.indexOf('image') >= 0 || acc.indexOf('*') >= 0) return el;
        if (!fallback) fallback = el;
      }
      return fallback;
    }

    function deliver(file, orig) {
      var target = pickTargetInput();
      if (target) {
        try {
          var dt = new DataTransfer();
          dt.items.add(file);
          target.files = dt.files;
          target.dispatchEvent(new Event('input', { bubbles: true }));
          target.dispatchEvent(new Event('change', { bubbles: true }));
          return;
        } catch (e) { /* 落到下面的退路 */ }
      }
      try { orig.click(); } catch (e2) { }
    }

    function openCamera(orig) {
      var inp = document.createElement('input');
      inp.type = 'file';
      inp.accept = 'image/*';
      inp.setAttribute('capture', 'environment');
      inp.setAttribute('data-dsh-cam', '1');
      inp.style.cssText = 'position:fixed;left:-9999px;top:0;width:1px;height:1px;opacity:0;';
      function cleanup() { setTimeout(function () { try { inp.remove(); } catch (e) { } }, 1000); }
      inp.addEventListener('change', function () {
        var f = inp.files && inp.files[0];
        cleanup();
        if (f) { deliver(f, orig); closeMenu(); }
      });
      inp.addEventListener('cancel', function () { cleanup(); closeMenu(); });
      document.body.appendChild(inp);
      inp.click();
    }

    function build(it) {
      var c = it.cloneNode(true);
      c.setAttribute('data-dsh-camera', '1');
      c.removeAttribute('id');
      if (c.getAttribute('aria-label')) c.setAttribute('aria-label', '拍照');
      var walker = document.createTreeWalker(c, NodeFilter.SHOW_TEXT, null, false);
      var n, done = false;
      while ((n = walker.nextNode())) {
        if (!n.nodeValue || !n.nodeValue.trim()) continue;
        n.nodeValue = done ? '' : '拍照';
        done = true;
      }
      var old = c.querySelector('svg');
      if (old && old.parentNode) {
        var box = document.createElement('div');
        box.innerHTML = CAM_SVG;
        var ns = box.firstChild;
        if (ns) {
          ['class', 'width', 'height', 'style'].forEach(function (k) {
            var v = old.getAttribute(k);
            if (v != null) ns.setAttribute(k, v);
          });
          old.parentNode.replaceChild(ns, old);
        }
      }
      c.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        openCamera(it);
      }, false);
      return c;
    }

    function inject() {
      var items = document.querySelectorAll('[role=menuitem]');
      for (var i = 0; i < items.length; i++) {
        var it = items[i];
        if (it.getAttribute('data-dsh-camera')) continue;
        if (textOf(it) !== '文件') continue;
        var parent = it.parentNode;
        if (!parent || parent.querySelector('[data-dsh-camera]')) continue;   // 已插入不重复
        try { parent.insertBefore(build(it), it.nextSibling); } catch (e) { }
      }
    }

    // 点「添加文件或调用指令」→ 武装 8 秒，等菜单出现
    document.addEventListener('click', function (ev) {
      var t = ev.target;
      var b = t && t.closest ? t.closest('button') : null;
      if (!b) return;
      if ((b.getAttribute('aria-label') || '').indexOf('添加文件') !== 0) return;
      armedUntil = Date.now() + 8000;
      setTimeout(inject, 0);
      setTimeout(inject, 150);
    }, true);

    new MutationObserver(function () {
      if (Date.now() < armedUntil) inject();
    }).observe(document.documentElement, { childList: true, subtree: true });
  })();

  /*
   * 【输入框附件缩略图点开放大】
   *
   * document 捕获阶段拦 click：命中 [class*=imageItem] 里的 [class*=thumbnail]（且不是移除按钮）、
   * 并且能取到图片地址（img.src 或 background-image，blob:/data:/http 都行）时，
   * 阻止 DSH 原有处理，打开全屏预览层（id=dsh-img-preview）。取不到地址就放行，不影响原行为。
   * 手势：双指缩放 1~6 倍、单指拖动（放大后）、双击放大/还原；点背景 / 右上角 × / Esc 关闭。
   * 返回键：App 的 onBackPressed 先调 __dshHandleBack，这里把它包一层，预览开着时先关预览。
   */
  (function dshImagePreview() {
    if (W.__dshImgPreviewPatch) return;
    W.__dshImgPreviewPatch = true;
    var ID = 'dsh-img-preview';
    var layer = null, img = null;
    var s = 1, tx = 0, ty = 0;
    var lastTap = 0, lastTapX = 0, lastTapY = 0, lastTouch = 0;
    var mode = '', d0 = 1, s0 = 1, sx = 0, sy = 0, tx0 = 0, ty0 = 0, moved = false;

    function srcOf(btn) {
      var im = btn.querySelector('img');
      if (im) {
        var u0 = im.currentSrc || im.src;
        if (u0) return u0;
      }
      var all = [btn].concat(Array.prototype.slice.call(btn.querySelectorAll('*')));
      for (var i = 0; i < all.length; i++) {
        var bg = '';
        try { bg = getComputedStyle(all[i]).backgroundImage || ''; } catch (e) { }
        var a = bg.indexOf('url(');
        if (a < 0) continue;
        var b = bg.indexOf(')', a);
        if (b < 0) continue;
        var u = bg.slice(a + 4, b).replace(/["']/g, '');
        if (u) return u;
      }
      return '';
    }

    function render() {
      if (!img) return;
      img.style.transform = 'translate(-50%,-50%) translate(' + tx + 'px,' + ty + 'px) scale(' + s + ')';
    }
    function clampPan() {
      if (!img) return;
      var mx = Math.max(0, (img.offsetWidth * s - window.innerWidth) / 2);
      var my = Math.max(0, (img.offsetHeight * s - window.innerHeight) / 2);
      tx = Math.max(-mx, Math.min(mx, tx));
      ty = Math.max(-my, Math.min(my, ty));
    }
    function reset() { s = 1; tx = 0; ty = 0; render(); }
    function toggleZoom() {
      if (s > 1.05) { reset(); } else { s = 2.5; tx = 0; ty = 0; render(); }
    }
    function close() {
      if (layer) { try { layer.remove(); } catch (e) { } }
      layer = null; img = null; mode = '';
      document.removeEventListener('keydown', onKey, true);
    }
    function onKey(ev) {
      if (ev.key === 'Escape' || ev.keyCode === 27) {
        ev.preventDefault();
        ev.stopPropagation();
        close();
      }
    }
    function dist(t) {
      var dx = t[0].clientX - t[1].clientX, dy = t[0].clientY - t[1].clientY;
      return Math.sqrt(dx * dx + dy * dy);
    }
    function isCloseBtn(ev) { return !!(ev.target && ev.target.id === ID + '-close'); }

    function onStart(ev) {
      if (isCloseBtn(ev)) return;
      ev.preventDefault();
      lastTouch = Date.now();
      var t = ev.touches;
      if (t.length >= 2) {
        mode = 'pinch'; d0 = dist(t) || 1; s0 = s; moved = true;
      } else if (t.length === 1) {
        mode = 'pan'; moved = false;
        sx = t[0].clientX; sy = t[0].clientY; tx0 = tx; ty0 = ty;
      }
    }
    function onMove(ev) {
      if (isCloseBtn(ev)) return;
      ev.preventDefault();
      var t = ev.touches;
      if (mode === 'pinch' && t.length >= 2) {
        s = Math.max(1, Math.min(6, s0 * dist(t) / d0));
        clampPan(); render();
      } else if (mode === 'pan' && t.length === 1) {
        var dx = t[0].clientX - sx, dy = t[0].clientY - sy;
        if (Math.abs(dx) > 6 || Math.abs(dy) > 6) moved = true;
        if (s > 1) { tx = tx0 + dx; ty = ty0 + dy; clampPan(); render(); }
      }
    }
    function onEnd(ev) {
      if (isCloseBtn(ev)) return;
      ev.preventDefault();
      lastTouch = Date.now();
      var t = ev.touches;
      if (t.length === 1) {
        mode = 'pan'; moved = true;
        sx = t[0].clientX; sy = t[0].clientY; tx0 = tx; ty0 = ty;
        return;
      }
      if (t.length >= 2) return;
      if (s < 1.02) { s = 1; tx = 0; ty = 0; render(); }
      if (mode === 'pan' && !moved) {
        var ct = ev.changedTouches && ev.changedTouches[0];
        if (ev.target === layer) { close(); return; }
        if (ct) {
          var now = Date.now();
          if (now - lastTap < 300 && Math.abs(ct.clientX - lastTapX) < 30 && Math.abs(ct.clientY - lastTapY) < 30) {
            lastTap = 0; toggleZoom();
          } else {
            lastTap = now; lastTapX = ct.clientX; lastTapY = ct.clientY;
          }
        }
      }
      mode = '';
    }
    function onCancel() { mode = ''; }

    function open(src) {
      close();
      layer = document.createElement('div');
      layer.id = ID;
      layer.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483000;background:rgba(0,0,0,.88);touch-action:none;overflow:hidden;-webkit-tap-highlight-color:transparent;';
      img = document.createElement('img');
      img.id = ID + '-img';
      img.alt = '';
      img.draggable = false;
      img.src = src;
      img.style.cssText = 'position:absolute;left:50%;top:50%;max-width:100%;max-height:100%;transform-origin:center center;user-select:none;-webkit-user-select:none;-webkit-user-drag:none;will-change:transform;touch-action:none;';
      var x = document.createElement('button');
      x.id = ID + '-close';
      x.type = 'button';
      x.setAttribute('aria-label', '关闭预览');
      x.textContent = '×';
      x.style.cssText = 'position:absolute;top:calc(env(safe-area-inset-top,0px) + 12px);right:12px;width:44px;height:44px;padding:0;border:0;border-radius:22px;background:rgba(255,255,255,.18);color:#fff;font-size:28px;line-height:44px;text-align:center;z-index:2;touch-action:manipulation;';
      x.addEventListener('click', function (ev) { ev.preventDefault(); ev.stopPropagation(); close(); });
      layer.addEventListener('click', function (ev) { if (ev.target === layer) close(); });
      img.addEventListener('dblclick', function (ev) {
        ev.preventDefault();
        if (Date.now() - lastTouch > 600) toggleZoom();
      });
      layer.addEventListener('touchstart', onStart, { passive: false });
      layer.addEventListener('touchmove', onMove, { passive: false });
      layer.addEventListener('touchend', onEnd, { passive: false });
      layer.addEventListener('touchcancel', onCancel, { passive: false });
      layer.appendChild(img);
      layer.appendChild(x);
      document.documentElement.appendChild(layer);
      s = 1; tx = 0; ty = 0; render();
      document.addEventListener('keydown', onKey, true);
    }

    document.addEventListener('click', function (ev) {
      var t = ev.target;
      if (!t || !t.closest) return;
      if (t.closest('#' + ID)) return;
      var th = t.closest('[class*=imageItem] [class*=thumbnail]');
      if (!th) return;
      if (t.closest('[class*=remove],button[aria-label^=移除]')) return;
      var src = srcOf(th);
      if (!src) return;   // 取不到图片地址就放行，走 DSH 原有行为
      ev.preventDefault();
      ev.stopPropagation();
      if (ev.stopImmediatePropagation) ev.stopImmediatePropagation();
      open(src);
    }, true);

    // 返回键：预览是最上层。App 的 onBackPressed 先调 __dshHandleBack，这里包一层。
    var prevBack = W.__dshHandleBack;
    W.__dshHandleBack = function () {
      try {
        if (document.getElementById(ID)) { close(); return 'true'; }
      } catch (e) { }
      return typeof prevBack === 'function' ? prevBack.apply(this, arguments) : 'false';
    };
  })();

  /**
   * 悬浮球 / 原子岛长按语音指令直投入口：
   * 将识别好的文本填入 DSH 聊天输入框（兼容 Lexical contenteditable 与普通 textarea），
   * 并按需自动点击发送按钮命令 DSH 立刻执行。
   */
  W.__dshVoiceCommand = function (text, autoSend) {
    try {
      var msg = String(text || '').trim();
      if (!msg) return 'EMPTY';
      // 找到可见的聊天输入框（优先 contenteditable，其次 textarea）
      var editors = document.querySelectorAll('[contenteditable="true"], textarea');
      var target = null;
      for (var i = editors.length - 1; i >= 0; i--) {
        var el = editors[i];
        var r = el.getBoundingClientRect();
        if (r.width > 40 && r.height > 16) { target = el; break; }
      }
      if (!target) return 'NO_EDITOR';

      // 临时放行键盘焦点保护，确保程序化 focus 生效
      W.__dshAllowVoiceFocusUntil = Date.now() + 2000;
      target.focus();

      if (target.tagName === 'TEXTAREA' || target.tagName === 'INPUT') {
        var proto = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value');
        if (proto && proto.set) proto.set.call(target, msg);
        else target.value = msg;
        target.dispatchEvent(new Event('input', { bubbles: true }));
      } else {
        // Lexical / Slate / ProseMirror：选中当前内容并用 execCommand('insertText') 触发真实编辑器事务
        try {
          var sel = window.getSelection();
          var range = document.createRange();
          range.selectNodeContents(target);
          sel.removeAllRanges();
          sel.addRange(range);
        } catch (e) {}
        var ok = false;
        try { ok = document.execCommand('insertText', false, msg); } catch (e) {}
        if (!ok) {
          target.textContent = msg;
          target.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: msg }));
        }
      }

      if (autoSend !== false) {
        setTimeout(function () {
          try {
            // 在编辑器附近的表单/输入容器内寻找发送按钮
            var scope = target;
            var sendBtn = null;
            var SEND_SEL = 'button[type="submit"], button[aria-label*="发送"], button[aria-label*="Send"], button[title*="发送"], button[title*="Send"]';
            for (var k = 0; k < 8 && scope; k++) {
              if (scope.querySelector) {
                var cands = scope.querySelectorAll(SEND_SEL);
                for (var c = cands.length - 1; c >= 0; c--) {
                  var b = cands[c];
                  var br = b.getBoundingClientRect();
                  if (br.width > 12 && br.height > 12 && !b.disabled) { sendBtn = b; break; }
                }
                if (sendBtn) break;
              }
              scope = scope.parentElement;
            }
            if (sendBtn) {
              sendBtn.click();
            } else {
              // 兜底：向输入框派发 Enter 提交
              target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
            }
          } catch (e) {}
        }, 160);
      }
      return 'OK';
    } catch (e) {
      return 'ERR:' + e;
    }
  };

  apply();

  W.__dshMobilePatch = apply;
})();
