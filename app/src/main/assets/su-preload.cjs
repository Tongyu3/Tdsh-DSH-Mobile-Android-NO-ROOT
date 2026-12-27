'use strict';
/**
 * Tdsh—su unified Node preload (NODE_OPTIONS=--require=<rootfs>/etc/su-preload.cjs)
 *
 * Modules:
 *   1. Bare-Android Runtime Shims (active when TDSH_SU_BARE=1):
 *      - os.userInfo() polyfill (Android has no /etc/passwd)
 *      - fs.link / fs.linkSync / fs.promises.link EACCES/EPERM fallback (replaces proot --link2symlink)
 *      - child_process rewriter (routes /bin/bash, /bin/sh, node, and glibc ELFs through ld-linux-aarch64.so.1 / busybox)
 *      - container path & bridge port shim (/run/dsh-phone/token, /sdcard/.dsh-phone, /app-data, 127.0.0.1:3099 -> 3199)
 *   2. Dual-Stack DNS Compat + Android Live DNS + Host /net/resolve Fallback (TDSH_DNS_MODE=auto|ipv4|native)
 *   3. Network-Switch Zombie Socket Recycler via undici diagnostics_channel (TDSH_NET_EPOCH!=0)
 */

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const dns = require('node:dns');
const http = require('node:http');
const net = require('node:net');
const childProcess = require('node:child_process');
const diagnosticsChannel = require('node:diagnostics_channel');
const { promisify } = require('node:util');
const mod = require('node:module');

const PRELOAD_MARKER = Symbol.for('tdsh.su.preload.v1');
if (globalThis[PRELOAD_MARKER]) {
  return;
}
globalThis[PRELOAD_MARKER] = true;

const IS_BARE = process.env.TDSH_SU_BARE === '1';
const ROOTFS = process.env.TDSH_ROOTFS || '';
const RUNTIME_DIR = process.env.TDSH_RUNTIME_DIR || ROOTFS;
const LOADER_BIN = process.env.TDSH_LOADER_BIN || '';
const LD_SO = process.env.TDSH_LOADER_INTERP || process.env.TDSH_LD_SO || (RUNTIME_DIR ? path.join(RUNTIME_DIR, 'lib', 'ld-linux-aarch64.so.1') : '');
const LIB_DIR = process.env.TDSH_LOADER_LIB_DIR || process.env.TDSH_LIB_DIR || (RUNTIME_DIR ? path.join(RUNTIME_DIR, 'lib') : '');
const BUSYBOX = RUNTIME_DIR ? path.join(RUNTIME_DIR, 'bin', 'busybox') : '';
const BASH_REAL = RUNTIME_DIR
  ? (fs.existsSync(path.join(RUNTIME_DIR, 'glibc', 'libexec', 'bash.real'))
      ? path.join(RUNTIME_DIR, 'glibc', 'libexec', 'bash.real')
      : path.join(RUNTIME_DIR, 'libexec', 'bash.real'))
  : '';
const NODE_REAL = process.env.TDSH_NODE_BIN || '';
function wrapGlibcExec(targetBin, extraArgs) {
  if (LOADER_BIN && LD_SO && LIB_DIR) {
    return { cmd: LOADER_BIN, args: ['--tdsh-interp', LD_SO, '--tdsh-lib-dir', LIB_DIR, '--', targetBin, ...extraArgs] };
  }
  return { cmd: LD_SO, args: ['--library-path', LIB_DIR, targetBin, ...extraArgs] };
}
const APP_BASE = process.env.TDSH_APP_BASE || '';
const SHARED_DIR = process.env.TDSH_SHARED_DIR || '';
const BRIDGE_PORT = parseInt(process.env.DSH_PHONE_PORT || '3099', 10) || 3099;
const TOKEN_FILE = process.env.DSH_PHONE_TOKEN_FILE || '';
const RESOLV_FILE = process.env.TDSH_RESOLV_FILE || (ROOTFS ? path.join(ROOTFS, 'etc', 'resolv.conf') : '');

// Keep pristine originals before any shims wrap them
const origFsReadFileSync = fs.readFileSync.bind(fs);
const origFsExistsSync = fs.existsSync.bind(fs);
const origFsStatSync = fs.statSync.bind(fs);
const origFsOpenSync = fs.openSync.bind(fs);
const origFsReadSync = fs.readSync.bind(fs);
const origFsCloseSync = fs.closeSync.bind(fs);
const origHttpRequest = http.request.bind(http);
const origHttpGet = http.get.bind(http);

// ============================================================================
// MODULE 1: BARE-ANDROID RUNTIME SHIMS (zero Ubuntu, zero proot)
// ============================================================================
if (IS_BARE) {
  // 1a. os.userInfo() polyfill when /etc/passwd does not exist on Android
  const origUserInfo = os.userInfo.bind(os);
  os.userInfo = function userInfo(options) {
    try {
      return origUserInfo(options);
    } catch (_err) {
      const uid = typeof process.getuid === 'function' ? process.getuid() : 0;
      const gid = typeof process.getgid === 'function' ? process.getgid() : 0;
      const homedir = process.env.HOME || (ROOTFS ? path.join(ROOTFS, 'root') : '/');
      const shell = process.env.SHELL || (ROOTFS ? path.join(ROOTFS, 'bin', 'sh') : '/system/bin/sh');
      const enc = options && options.encoding;
      if (enc === 'buffer') {
        return {
          uid,
          gid,
          username: Buffer.from('root'),
          homedir: Buffer.from(homedir),
          shell: Buffer.from(shell),
        };
      }
      return { uid, gid, username: 'root', homedir, shell };
    }
  };

  // 1a-2. os.cpus() polyfill when Android 15/16 SELinux blocks /proc/stat (returns [])
  const origCpus = os.cpus.bind(os);
  os.cpus = function cpus() {
    try {
      const list = origCpus();
      if (Array.isArray(list) && list.length > 0) return list;
    } catch (_err) { /* fallback below */ }
    let count = 4;
    try {
      if (typeof os.availableParallelism === 'function') {
        const p = os.availableParallelism();
        if (Number.isInteger(p) && p > 0) count = p;
      }
    } catch (_err) { /* keep 4 */ }
    const out = [];
    for (let i = 0; i < count; i++) {
      out.push({ model: 'ARM64', speed: 2000, times: { user: 0, nice: 0, sys: 0, idle: 0, irq: 0 } });
    }
    return out;
  };

  // 1b. Container path rewrite for bundled Tdsh plugins (dsh-phone / dsh-vscreen / dsh-tts)
  function rewriteContainerPath(p) {
    if (typeof p !== 'string' || !p.startsWith('/')) return p;
    if (TOKEN_FILE && (p === '/run/dsh-phone/token' || p === '/run/dsh-phone/token/')) {
      return TOKEN_FILE;
    }
    if (SHARED_DIR && SHARED_DIR !== '/sdcard/.dsh-phone') {
      if (p === '/sdcard/.dsh-phone') return SHARED_DIR;
      if (p.startsWith('/sdcard/.dsh-phone/')) {
        return SHARED_DIR + p.slice('/sdcard/.dsh-phone'.length);
      }
    }
    if (APP_BASE) {
      if (p === '/app-data') return APP_BASE;
      if (p.startsWith('/app-data/')) {
        return APP_BASE + p.slice('/app-data'.length);
      }
    }
    if (RUNTIME_DIR) {
      if (p === '/tmp') return path.join(RUNTIME_DIR, 'tmp');
      if (p.startsWith('/tmp/')) return path.join(RUNTIME_DIR, 'tmp', p.slice('/tmp/'.length));
    }
    if (ROOTFS) {
      if (p === '/etc/resolv.conf' && RESOLV_FILE) return RESOLV_FILE;
      if (p === '/etc/ssl/certs/ca-certificates.crt') {
        return path.join(ROOTFS, 'etc', 'ssl', 'certs', 'ca-certificates.crt');
      }
      if (p === '/root') return path.join(ROOTFS, 'root');
      if (p.startsWith('/root/')) return path.join(ROOTFS, p.slice(1));
      if (p.startsWith('/opt/') || p.startsWith('/usr/') || p === '/etc/os-release' || p === '/etc/hostname') {
        if (!origFsExistsSync(p)) {
          const mapped = path.join(ROOTFS, p.slice(1));
          if (origFsExistsSync(mapped)) return mapped;
        }
      }
    }
    return p;
  }

  // 1c. fs.link SELinux EACCES/EPERM fallback (replaces proot --link2symlink)
  // MUST use copyFile(COPYFILE_EXCL) rather than symlink: DSH attachment publishing
  // does link(tmp, target) -> unlink(tmp) -> chmod(target, 0o400); a symlink becomes
  // dangling immediately after unlink(tmp) and fails chmod with ENOENT, while
  // COPYFILE_EXCL preserves exact EEXIST deduplication semantics and keeps target durable.
  const origLink = fs.link.bind(fs);
  const origLinkSync = fs.linkSync.bind(fs);
  const origPromisesLink = fs.promises.link.bind(fs.promises);
  const origCopyFile = fs.copyFile.bind(fs);
  const origCopyFileSync = fs.copyFileSync.bind(fs);
  const origPromisesCopyFile = fs.promises.copyFile.bind(fs.promises);
  const COPY_EXCL = (fs.constants && typeof fs.constants.COPYFILE_EXCL === 'number')
    ? fs.constants.COPYFILE_EXCL
    : 1;
  const isLinkDenied = (e) => e && (e.code === 'EACCES' || e.code === 'EPERM' || e.code === 'EXDEV');

  fs.linkSync = function linkSync(existingPath, newPath) {
    const src = rewriteContainerPath(existingPath);
    const dst = rewriteContainerPath(newPath);
    try {
      return origLinkSync(src, dst);
    } catch (err) {
      if (!isLinkDenied(err)) throw err;
      return origCopyFileSync(src, dst, COPY_EXCL);
    }
  };

  fs.link = function link(existingPath, newPath, cb) {
    const src = rewriteContainerPath(existingPath);
    const dst = rewriteContainerPath(newPath);
    return origLink(src, dst, (err) => {
      if (!err || !isLinkDenied(err)) return cb && cb(err);
      origCopyFile(src, dst, COPY_EXCL, cb);
    });
  };

  fs.promises.link = async function promisesLink(existingPath, newPath) {
    const src = rewriteContainerPath(existingPath);
    const dst = rewriteContainerPath(newPath);
    try {
      return await origPromisesLink(src, dst);
    } catch (err) {
      if (!isLinkDenied(err)) throw err;
      return await origPromisesCopyFile(src, dst, COPY_EXCL);
    }
  };

  for (const fn of [
    'readFileSync', 'readFile', 'writeFileSync', 'writeFile', 'appendFileSync', 'appendFile',
    'existsSync', 'statSync', 'stat', 'lstatSync', 'lstat', 'mkdirSync', 'mkdir',
    'readdirSync', 'readdir', 'unlinkSync', 'unlink', 'openSync', 'open', 'accessSync', 'access',
    'watch', 'watchFile', 'unwatchFile', 'chmodSync', 'chmod', 'chownSync', 'chown',
    'utimesSync', 'utimes', 'truncateSync', 'truncate', 'rmSync', 'rm', 'rmdirSync', 'rmdir',
    'readlinkSync', 'readlink', 'statfsSync', 'statfs', 'createReadStream', 'createWriteStream',
  ]) {
    const orig = fs[fn];
    if (typeof orig === 'function') {
      fs[fn] = function wrappedFsPath(p, ...rest) {
        return orig.call(fs, rewriteContainerPath(p), ...rest);
      };
    }
  }
  for (const fn of ['renameSync', 'rename', 'copyFileSync', 'copyFile', 'cpSync', 'cp']) {
    const orig = fs[fn];
    if (typeof orig === 'function') {
      fs[fn] = function wrappedFsTwoPaths(src, dst, ...rest) {
        return orig.call(fs, rewriteContainerPath(src), rewriteContainerPath(dst), ...rest);
      };
    }
  }
  for (const fn of ['symlinkSync', 'symlink']) {
    const orig = fs[fn];
    if (typeof orig === 'function') {
      fs[fn] = function wrappedFsSymlink(target, dst, ...rest) {
        return orig.call(fs, target, rewriteContainerPath(dst), ...rest);
      };
    }
  }
  for (const fn of [
    'readFile', 'writeFile', 'appendFile', 'stat', 'lstat', 'mkdir', 'readdir', 'unlink', 'access',
    'chmod', 'chown', 'utimes', 'truncate', 'rm', 'rmdir', 'readlink', 'statfs',
  ]) {
    const orig = fs.promises[fn];
    if (typeof orig === 'function') {
      fs.promises[fn] = function wrappedFsPromisesPath(p, ...rest) {
        return orig.call(fs.promises, rewriteContainerPath(p), ...rest);
      };
    }
  }
  for (const fn of ['rename', 'copyFile', 'cp']) {
    const orig = fs.promises[fn];
    if (typeof orig === 'function') {
      fs.promises[fn] = function wrappedFsPromisesTwoPaths(src, dst, ...rest) {
        return orig.call(fs.promises, rewriteContainerPath(src), rewriteContainerPath(dst), ...rest);
      };
    }
  }
  if (typeof fs.promises.symlink === 'function') {
    const origPromSym = fs.promises.symlink;
    fs.promises.symlink = function wrappedFsPromisesSymlink(target, dst, ...rest) {
      return origPromSym.call(fs.promises, target, rewriteContainerPath(dst), ...rest);
    };
  }

  // 1c-2. Bare-Android system-ancestor read-only open/fsync guard for fs.promises.open:
  // @deepseek-ai/dsh-attachment-local's ensureDurableHome() walks parent directories
  // all the way up to '/' calling open(dir, O_RDONLY) + handle.sync(). On bare Android
  // (no proot), app uid only has --x on /data/user/0, /data/user, /data, and /, so
  // open() fails with EACCES and blocks 100% of file/image uploads. Only strict
  // system ancestors above our app sandbox opened read-only are shimmed here.
  const BARE_ANCESTORS = new Set(['/', '/data', '/data/data', '/data/user', '/data/user/0']);
  for (const seed of [APP_BASE, ROOTFS].filter(Boolean)) {
    let cur = path.resolve(seed);
    while (true) {
      const parent = path.dirname(cur);
      if (!parent || parent === cur) {
        if (cur) BARE_ANCESTORS.add(cur);
        break;
      }
      BARE_ANCESTORS.add(parent);
      cur = parent;
    }
  }
  const origPromisesOpen = fs.promises.open.bind(fs.promises);
  const { fileURLToPath } = require('node:url');

  function toPathString(p) {
    if (typeof p === 'string') return p;
    if (Buffer.isBuffer(p)) return p.toString('utf8');
    if (p instanceof URL && p.protocol === 'file:') {
      try { return fileURLToPath(p); } catch (_e) { return ''; }
    }
    return '';
  }

  function isReadOnlyOpenFlag(flags) {
    if (flags === undefined || flags === null) return true;
    if (typeof flags === 'string') return flags === 'r';
    if (typeof flags === 'number') {
      const writeMask = (fs.constants.O_WRONLY || 1)
        | (fs.constants.O_RDWR || 2)
        | (fs.constants.O_CREAT || 0)
        | (fs.constants.O_TRUNC || 0)
        | (fs.constants.O_APPEND || 0);
      return (flags & writeMask) === 0;
    }
    return false;
  }

  const isAncestorSyncIgnorable = (e) => e && (
    e.code === 'EACCES' || e.code === 'EPERM' || e.code === 'EINVAL' || e.code === 'EROFS'
  );

  fs.promises.open = async function wrappedPromisesOpen(p, flags, mode) {
    const rp = rewriteContainerPath(p);
    const strPath = toPathString(rp);
    const isBareAncestor = Boolean(
      strPath && isReadOnlyOpenFlag(flags) && BARE_ANCESTORS.has(path.resolve(strPath))
    );
    if (!isBareAncestor) {
      return origPromisesOpen(rp, flags, mode);
    }
    try {
      const fh = await origPromisesOpen(rp, flags, mode);
      if (fh && typeof fh.sync === 'function') {
        const origSync = fh.sync.bind(fh);
        fh.sync = async function wrappedAncestorSync() {
          try {
            return await origSync();
          } catch (se) {
            if (isAncestorSyncIgnorable(se)) return;
            throw se;
          }
        };
      }
      if (fh && typeof fh.datasync === 'function') {
        const origDataSync = fh.datasync.bind(fh);
        fh.datasync = async function wrappedAncestorDataSync() {
          try {
            return await origDataSync();
          } catch (se) {
            if (isAncestorSyncIgnorable(se)) return;
            throw se;
          }
        };
      }
      return fh;
    } catch (err) {
      if (err && (err.code === 'EACCES' || err.code === 'EPERM')) {
        return {
          fd: -1,
          async sync() {},
          async datasync() {},
          async close() {},
        };
      }
      throw err;
    }
  };

  // 1c-3. PRoot --link2symlink (.l2s.<hash>.<nlink>) transparent compatibility shim:
  // When switching an existing PRoot/Ubuntu user to NATIVE_LOADER_EXP or EXPRESS_SU without
  // mutating rootfs/, pnpm store files linked under PRoot remain symlinks pointing to
  // `.l2s.<hash>.0002`. Without PRoot's syscall filter, Node ESM/CJS realpath follows them to
  // `.0002` and throws ERR_UNKNOWN_FILE_EXTENSION (and breaks __dirname / relative imports).
  // Here we emulate exact PRoot --link2symlink semantics in user space: realpath resolves
  // directory symlinks (preserving pnpm's .pnpm peer resolution) and stops only at leaf `.l2s.`
  // symlinks, leaving every file on disk untouched and COMPAT_PROOT 100% intact.
  const { pathToFileURL } = require('node:url');
  const L2S_BASE_RE = /^\.l2s\..+\.\d{4}$/;
  const isL2sBasename = (p) => typeof p === 'string' && L2S_BASE_RE.test(path.basename(p));

  const origRealpathSync = fs.realpathSync.bind(fs);
  const origRealpathSyncNative = typeof fs.realpathSync.native === 'function'
    ? fs.realpathSync.native.bind(fs)
    : origRealpathSync;
  const origRealpath = fs.realpath.bind(fs);
  const origRealpathNative = typeof fs.realpath.native === 'function'
    ? fs.realpath.native.bind(fs)
    : origRealpath;
  const origPromisesRealpath = fs.promises.realpath.bind(fs.promises);
  const origReadlinkSync = fs.readlinkSync.bind(fs);
  const origLstatSyncRaw = fs.lstatSync.bind(fs);
  const origStatSyncRaw = fs.statSync.bind(fs);

  function unL2sPath(inputPath, resolvedPath) {
    const resStr = toPathString(resolvedPath);
    if (!resStr || !isL2sBasename(resStr)) return resolvedPath;
    const inStr = toPathString(inputPath);
    if (!inStr) return resolvedPath;
    const base = path.basename(inStr);
    if (!base || isL2sBasename(base)) return resolvedPath;
    try {
      const realParent = origRealpathSync(path.dirname(inStr));
      const logical = path.join(realParent, base);
      return Buffer.isBuffer(resolvedPath) ? Buffer.from(logical) : logical;
    } catch (_e) {
      return resolvedPath;
    }
  }

  fs.realpathSync = function wrappedRealpathSync(p, options) {
    const rp = rewriteContainerPath(p);
    return unL2sPath(rp, origRealpathSync(rp, options));
  };
  fs.realpathSync.native = function wrappedRealpathSyncNative(p, options) {
    const rp = rewriteContainerPath(p);
    return unL2sPath(rp, origRealpathSyncNative(rp, options));
  };
  fs.realpath = function wrappedRealpath(p, options, cb) {
    const rp = rewriteContainerPath(p);
    if (typeof options === 'function') {
      return origRealpath(rp, (err, res) => options(err, err ? res : unL2sPath(rp, res)));
    }
    return origRealpath(rp, options, (err, res) => cb && cb(err, err ? res : unL2sPath(rp, res)));
  };
  fs.realpath.native = function wrappedRealpathNative(p, options, cb) {
    const rp = rewriteContainerPath(p);
    if (typeof options === 'function') {
      return origRealpathNative(rp, (err, res) => options(err, err ? res : unL2sPath(rp, res)));
    }
    return origRealpathNative(rp, options, (err, res) => cb && cb(err, err ? res : unL2sPath(rp, res)));
  };
  fs.promises.realpath = async function wrappedPromisesRealpath(p, options) {
    const rp = rewriteContainerPath(p);
    return unL2sPath(rp, await origPromisesRealpath(rp, options));
  };

  function maybeHideL2sLstatSync(p, options, st) {
    if (!st || typeof st.isSymbolicLink !== 'function' || !st.isSymbolicLink()) return st;
    try {
      const target = origReadlinkSync(p);
      if (isL2sBasename(toPathString(target))) {
        return origStatSyncRaw(p, options);
      }
    } catch (_e) { /* ignore */ }
    return st;
  }
  fs.lstatSync = function wrappedL2sLstatSync(p, options) {
    const rp = rewriteContainerPath(p);
    return maybeHideL2sLstatSync(rp, options, origLstatSyncRaw(rp, options));
  };
  const origPromisesLstatRaw = fs.promises.lstat.bind(fs.promises);
  const origPromisesStatRaw = fs.promises.stat.bind(fs.promises);
  const origPromisesReadlinkRaw = fs.promises.readlink.bind(fs.promises);
  fs.promises.lstat = async function wrappedL2sPromisesLstat(p, options) {
    const rp = rewriteContainerPath(p);
    const st = await origPromisesLstatRaw(rp, options);
    if (st && typeof st.isSymbolicLink === 'function' && st.isSymbolicLink()) {
      try {
        const target = await origPromisesReadlinkRaw(rp);
        if (isL2sBasename(toPathString(target))) {
          return await origPromisesStatRaw(rp, options);
        }
      } catch (_e) { /* ignore */ }
    }
    return st;
  };

  if (typeof mod.registerHooks === 'function') {
    const l2sFormatMap = new Map();
    const pkgTypeCache = new Map();

    function getNearestPackageType(startDir) {
      let cur = startDir;
      const visited = [];
      while (cur) {
        if (pkgTypeCache.has(cur)) {
          const cached = pkgTypeCache.get(cur);
          for (const d of visited) pkgTypeCache.set(d, cached);
          return cached;
        }
        visited.push(cur);
        const pj = path.join(cur, 'package.json');
        try {
          const raw = origFsReadFileSync(pj, 'utf8');
          const parsed = JSON.parse(raw);
          const t = parsed && parsed.type === 'module' ? 'module' : 'commonjs';
          for (const d of visited) pkgTypeCache.set(d, t);
          return t;
        } catch (_e) { /* continue up */ }
        const parent = path.dirname(cur);
        if (!parent || parent === cur) break;
        cur = parent;
      }
      for (const d of visited) pkgTypeCache.set(d, 'commonjs');
      return 'commonjs';
    }

    function inferL2sFormat(logicalPath) {
      const ext = path.extname(logicalPath).toLowerCase();
      if (ext === '.mjs') return 'module';
      if (ext === '.cjs') return 'commonjs';
      if (ext === '.json') return 'json';
      if (ext === '.wasm') return 'wasm';
      return getNearestPackageType(path.dirname(logicalPath));
    }

    function matchesRealTarget(cand, realTarget) {
      try {
        return origRealpathSync(cand) === realTarget;
      } catch (_e) {
        return false;
      }
    }

    function canonicalLogicalFile(cand) {
      try {
        return path.join(origRealpathSync(path.dirname(cand)), path.basename(cand));
      } catch (_e) {
        return cand;
      }
    }

    function findMatchingFileInDir(dir, realTarget, depth) {
      if (depth > 4) return null;
      let entries;
      try {
        entries = fs.readdirSync(dir, { withFileTypes: true });
      } catch (_e) {
        return null;
      }
      const subdirs = [];
      for (const ent of entries) {
        if (ent.name === 'node_modules' || ent.name === '.git') continue;
        const full = path.join(dir, ent.name);
        if (ent.isDirectory()) {
          subdirs.push(full);
          continue;
        }
        if (/\.(m?js|cjs|json|wasm|node)$/i.test(ent.name) && matchesRealTarget(full, realTarget)) {
          return canonicalLogicalFile(full);
        }
      }
      for (const sd of subdirs) {
        const hit = findMatchingFileInDir(sd, realTarget, depth + 1);
        if (hit) return hit;
      }
      return null;
    }

    function parseBarePkg(spec) {
      if (spec.startsWith('@')) {
        const parts = spec.split('/');
        if (parts.length < 2) return null;
        return {
          pkgName: parts[0] + '/' + parts[1],
          subpath: parts.length > 2 ? parts.slice(2).join('/') : '',
        };
      }
      const idx = spec.indexOf('/');
      return idx === -1
        ? { pkgName: spec, subpath: '' }
        : { pkgName: spec.slice(0, idx), subpath: spec.slice(idx + 1) };
    }

    function resolveLogicalL2sPath(specifier, parentURL, realTarget) {
      // 1. file:// URL specifier
      if (specifier.startsWith('file://')) {
        try {
          const p = fileURLToPath(specifier);
          const cand = canonicalLogicalFile(p);
          if (matchesRealTarget(cand, realTarget)) return cand;
        } catch (_e) { /* fallthrough */ }
      }
      // 2. Relative or absolute path specifier
      if (specifier.startsWith('./') || specifier.startsWith('../') || specifier.startsWith('/')) {
        let baseDir = process.cwd();
        if (parentURL && parentURL.startsWith('file://')) {
          try { baseDir = path.dirname(fileURLToPath(parentURL)); } catch (_e) { /* ignore */ }
        }
        const raw = specifier.startsWith('/')
          ? rewriteContainerPath(specifier)
          : path.resolve(baseDir, specifier);
        const candidates = [
          raw,
          raw + '.js', raw + '.mjs', raw + '.cjs', raw + '.json',
          path.join(raw, 'index.js'), path.join(raw, 'index.mjs'), path.join(raw, 'index.cjs'),
        ];
        for (const c of candidates) {
          if (matchesRealTarget(c, realTarget)) return canonicalLogicalFile(c);
        }
      }
      // 3. Bare package specifier (e.g. dsh-phone, @scope/pkg/sub)
      const parsed = parseBarePkg(specifier);
      if (parsed) {
        const roots = [];
        if (parentURL && parentURL.startsWith('file://')) {
          try { roots.push(path.dirname(fileURLToPath(parentURL))); } catch (_e) { /* ignore */ }
        }
        roots.push(process.cwd());
        if (ROOTFS) roots.push(path.join(ROOTFS, 'root', '.dsh', 'profiles', 'web'));
        const seenDirs = new Set();
        for (const start of roots) {
          let cur = start;
          while (cur && !seenDirs.has(cur)) {
            seenDirs.add(cur);
            const pkgDir = path.join(cur, 'node_modules', parsed.pkgName);
            let realPkgDir = null;
            try {
              realPkgDir = origRealpathSync(pkgDir);
            } catch (_e) { /* not here */ }
            if (realPkgDir) {
              const quick = [];
              if (parsed.subpath) {
                const sub = path.join(realPkgDir, parsed.subpath);
                quick.push(sub, sub + '.js', sub + '.mjs', sub + '.cjs', sub + '.json',
                  path.join(sub, 'index.js'), path.join(sub, 'index.mjs'), path.join(sub, 'index.cjs'));
              } else {
                try {
                  const pj = JSON.parse(origFsReadFileSync(path.join(realPkgDir, 'package.json'), 'utf8'));
                  if (typeof pj.main === 'string') quick.push(path.resolve(realPkgDir, pj.main));
                  if (typeof pj.module === 'string') quick.push(path.resolve(realPkgDir, pj.module));
                  if (typeof pj.exports === 'string') quick.push(path.resolve(realPkgDir, pj.exports));
                } catch (_e) { /* ignore */ }
                quick.push(
                  path.join(realPkgDir, 'index.js'),
                  path.join(realPkgDir, 'index.mjs'),
                  path.join(realPkgDir, 'index.cjs'),
                  path.join(realPkgDir, 'lib', 'index.js'),
                  path.join(realPkgDir, 'dist', 'index.js')
                );
              }
              for (const q of quick) {
                if (matchesRealTarget(q, realTarget)) return canonicalLogicalFile(q);
              }
              const scanned = findMatchingFileInDir(realPkgDir, realTarget, 0);
              if (scanned) return scanned;
            }
            const parent = path.dirname(cur);
            if (!parent || parent === cur) break;
            cur = parent;
          }
        }
      }
      return null;
    }

    try {
      mod.registerHooks({
        resolve(specifier, context, nextResolve) {
          const res = nextResolve(specifier, context);
          if (!res || typeof res.url !== 'string' || !res.url.startsWith('file://') || !res.url.includes('/.l2s.')) {
            return res;
          }
          let realTarget;
          try {
            realTarget = fileURLToPath(res.url);
          } catch (_e) {
            return res;
          }
          if (!isL2sBasename(realTarget)) return res;
          const logical = resolveLogicalL2sPath(specifier, context && context.parentURL, realTarget);
          if (!logical) return res;
          const logicalUrl = pathToFileURL(logical).href;
          const format = inferL2sFormat(logical);
          l2sFormatMap.set(logicalUrl, { format, filePath: logical });
          return { url: logicalUrl, format, shortCircuit: true };
        },
        load(url, context, nextLoad) {
          const entry = l2sFormatMap.get(url);
          if (!entry) return nextLoad(url, context);
          if (entry.format === 'commonjs') {
            return {
              format: 'commonjs',
              source: origFsReadFileSync(entry.filePath, 'utf8'),
              shortCircuit: true,
            };
          }
          return {
            format: entry.format,
            source: origFsReadFileSync(entry.filePath),
            shortCircuit: true,
          };
        },
      });
    } catch (_e) {
      // Older Node without module.registerHooks falls back to fs.realpathSync shim above.
    }
  }

  // DSH compares canonical session directories with durable workspace paths.
  // Only its workspace registry should see the PRoot namespace. In particular,
  // never change the realpath used by Node's module loader or plugin storage.
  if (ROOTFS && typeof mod.registerHooks === 'function') {
    const home = path.resolve(ROOTFS, 'root');
    const key = Symbol.for('tdsh.workspace.paths.v1');
    const fsView = 'tdsh:workspace-fs';
    const originalEntries = new Set();
    const workspaceEntry = /\/@deepseek-ai\/dsh-workspace\/lib\/index\.js(?:[?#]|$)/;
    const patched = new WeakSet();
    function logicalDirectory(p, realHome) {
      if (typeof p !== 'string' || !realHome) return p;
      for (const base of [realHome, home]) {
        if (p === base) return '/root';
        if (p.startsWith(base + path.sep) && path.normalize(p) === p) {
          return '/root/' + p.slice(base.length + 1).split(path.sep).join('/');
        }
      }
      return p;
    }
    function trustedHome() {
      try {
        if (!origLstatSyncRaw(home).isDirectory()) return undefined;
        return origRealpathSyncNative(home);
      } catch { return undefined; }
    }
    async function workspaceRealpath(input, opts) {
      // Resolve first: a symlink to an unrelated directory must never match
      // the old workspace merely because its spelling begins with /root.
      const resolved = await origPromisesRealpath(rewriteContainerPath(input), opts);
      return logicalDirectory(resolved, trustedHome());
    }
    function adaptRegistry(Registry) {
      const proto = Registry && Registry.prototype;
      if (!proto || patched.has(proto) || typeof proto.rebuildEntities !== 'function') return;
      const rebuild = proto.rebuildEntities;
      proto.rebuildEntities = function (...args) {
        const result = rebuild.apply(this, args);
        const realHome = trustedHome();
        const host = this.host;
        if (!realHome || !(this.entities instanceof Map) || !host ||
            typeof host.candidateMatches !== 'function') return result;
        // update() filters against the original durable record, not the view.
        // Never rename, merge, or rewrite existing records or session headers.
        if (!patched.has(host)) {
          const matches = host.candidateMatches;
          host.candidateMatches = (id, p) => matches.call(host, id, logicalDirectory(p, realHome));
          patched.add(host);
        }
        for (const entity of this.entities.values()) {
          const desc = Object.getOwnPropertyDescriptor(entity, 'record');
          if (!desc?.configurable || !desc.writable || !desc.value ||
              logicalDirectory(desc.value.path, realHome) === desc.value.path) continue;
          // Entity.mutate replaces its snapshot after each durable update.
          // Keep presenting its logical name even after a rename or reordering.
          let view;
          Object.defineProperty(entity, 'record', {
            enumerable: desc.enumerable, configurable: true,
            get() { return view; },
            set(record) { view = { ...record, path: logicalDirectory(record.path, realHome) }; },
          });
          entity.record = desc.value;
        }
        return result;
      };
      patched.add(proto);
    }
    globalThis[key] = Object.freeze({ workspaceRealpath, adaptRegistry });
    // A narrow ESM facade keeps the official module and its source intact.
    mod.registerHooks({
      resolve(specifier, context, nextResolve) {
        const parent = context.parentURL || '';
        if ((specifier === 'node:fs/promises' || specifier === 'fs/promises') &&
            workspaceEntry.test(parent)) {
          return { url: fsView, format: 'module', shortCircuit: true };
        }
        return nextResolve(specifier, context);
      },
      load(url, context, nextLoad) {
        const bridge = "globalThis[Symbol.for('tdsh.workspace.paths.v1')]";
        if (url === fsView) {
          return { format: 'module', shortCircuit: true, source:
            "export * from 'node:fs/promises'; export { default } from 'node:fs/promises'; " +
            'export const realpath = ' + bridge + '.workspaceRealpath;' };
        }
        if (url.startsWith('file:') && workspaceEntry.test(url) && !originalEntries.has(url)) {
          // Keep import.meta.resolve/require.resolve pointing at a real file.
          const original = new URL(url);
          original.searchParams.set('tdsh_workspace_original', '1');
          originalEntries.add(original.href);
          const sourceUrl = JSON.stringify(original.href);
          return { format: 'module', shortCircuit: true, source:
            'import * as ws from ' + sourceUrl + '; export * from ' + sourceUrl +
            '; export { default } from ' + sourceUrl + '; ' + bridge + '.adaptRegistry(ws.WorkspaceRegistry);' };
        }
        return nextLoad(url, context);
      },
    });
  }

  // 1d. Redirect loopback bridge port 3099 -> BRIDGE_PORT (3199) for bundled plugins
  if (BRIDGE_PORT !== 3099) {
    function rewriteBridgeReqArgs(args) {
      if (!args.length) return args;
      const first = args[0];
      if (typeof first === 'string' && /^https?:\/\/(127\.0\.0\.1|localhost):3099(\/|\?|$)/.test(first)) {
        const copy = args.slice();
        copy[0] = first.replace(':3099', ':' + BRIDGE_PORT);
        return copy;
      }
      if (first instanceof URL && (first.hostname === '127.0.0.1' || first.hostname === 'localhost') && String(first.port) === '3099') {
        const u = new URL(first.href);
        u.port = String(BRIDGE_PORT);
        const copy = args.slice();
        copy[0] = u;
        return copy;
      }
      if (first && typeof first === 'object') {
        const host = first.hostname || first.host || '127.0.0.1';
        if ((host === '127.0.0.1' || host === 'localhost') && Number(first.port) === 3099) {
          const copy = args.slice();
          copy[0] = Object.assign({}, first, { port: BRIDGE_PORT });
          return copy;
        }
      }
      return args;
    }
    http.request = function wrappedHttpRequest(...args) {
      return origHttpRequest(...rewriteBridgeReqArgs(args));
    };
    http.get = function wrappedHttpGet(...args) {
      return origHttpGet(...rewriteBridgeReqArgs(args));
    };

    // Also rewrite raw TCP connections to 127.0.0.1:3099 / localhost:3099 -> BRIDGE_PORT
    const origSocketConnect = net.Socket.prototype.connect;
    net.Socket.prototype.connect = function wrappedSocketConnect(...args) {
      try {
        if (args.length && args[0] && typeof args[0] === 'object') {
          const opts = Array.isArray(args[0]) ? args[0][0] : args[0];
          if (opts && typeof opts === 'object' && Number(opts.port) === 3099) {
            const h = opts.host || opts.hostname || '127.0.0.1';
            if (h === '127.0.0.1' || h === 'localhost' || h === '::1') {
              opts.port = BRIDGE_PORT;
            }
          }
        } else if (typeof args[0] === 'number' && args[0] === 3099) {
          const h = typeof args[1] === 'string' ? args[1] : '127.0.0.1';
          if (h === '127.0.0.1' || h === 'localhost' || h === '::1') {
            args[0] = BRIDGE_PORT;
          }
        }
      } catch (_e) {}
      return origSocketConnect.apply(this, args);
    };
  }

  // 1e. child_process rewriter: translate /bin/bash, /bin/sh, /usr/bin/env, node, pnpm, shebangs, and glibc ELFs
  const elfCache = new Map();
  const shebangCache = new Map();
  const PNPM_CJS = ROOTFS ? path.join(ROOTFS, 'opt', 'pnpm-9', 'bin', 'pnpm.cjs') : '';
  const PNPX_CJS = ROOTFS ? path.join(ROOTFS, 'opt', 'pnpm-9', 'bin', 'pnpx.cjs') : '';

  function needsGlibcLoader(binPath) {
    if (!binPath || !LD_SO || !LIB_DIR) return false;
    if (binPath === LD_SO || binPath === BUSYBOX) return false;
    if (elfCache.has(binPath)) return elfCache.get(binPath);
    let result = false;
    try {
      const st = origFsStatSync(binPath);
      if (st.isFile() && st.size > 64) {
        const fd = origFsOpenSync(binPath, 'r');
        try {
          const buf = Buffer.alloc(4096);
          const n = origFsReadSync(fd, buf, 0, buf.length, 0);
          if (n >= 64 && buf[0] === 0x7f && buf[1] === 0x45 && buf[2] === 0x4c && buf[3] === 0x46) {
            const head = buf.slice(0, n).toString('latin1');
            if (head.includes('ld-linux-aarch64.so.1') || head.includes('ld-linux.so')) {
              result = true;
            }
          }
        } finally {
          origFsCloseSync(fd);
        }
      }
    } catch (_e) {
      result = false;
    }
    if (elfCache.size > 256) elfCache.clear();
    elfCache.set(binPath, result);
    return result;
  }

  // Inspect '#!' shebang so '#!/usr/bin/env node' / '#!/bin/bash' scripts run on bare Android
  function inspectShebang(binPath) {
    if (!binPath) return null;
    if (shebangCache.has(binPath)) return shebangCache.get(binPath);
    let result = null;
    try {
      const st = origFsStatSync(binPath);
      if (st.isFile() && st.size > 2) {
        const fd = origFsOpenSync(binPath, 'r');
        try {
          const buf = Buffer.alloc(192);
          const n = origFsReadSync(fd, buf, 0, buf.length, 0);
          if (n >= 3 && buf[0] === 0x23 && buf[1] === 0x21) { // '#!'
            const firstLine = buf.slice(2, n).toString('utf8').split(/\r?\n/, 1)[0].trim();
            const parts = firstLine.split(/\s+/).filter(Boolean);
            if (parts.length > 0) {
              const interp = parts[0];
              if (interp === '/usr/bin/env' || interp === '/bin/env') {
                let idx = 1;
                while (idx < parts.length && parts[idx].startsWith('-')) idx++;
                const prog = parts[idx] || '';
                const extra = parts.slice(idx + 1);
                result = { kind: 'env', prog, extra };
              } else if (interp === '/bin/bash' || interp === '/usr/bin/bash') {
                result = { kind: 'bash', extra: parts.slice(1) };
              } else if (interp === '/bin/sh' || interp === '/usr/bin/sh') {
                result = { kind: 'sh', extra: parts.slice(1) };
              } else if (interp === '/usr/bin/node' || interp === '/usr/local/bin/node') {
                result = { kind: 'node', extra: parts.slice(1) };
              }
            }
          }
        } finally {
          origFsCloseSync(fd);
        }
      }
    } catch (_e) {
      result = null;
    }
    if (shebangCache.size > 256) shebangCache.clear();
    shebangCache.set(binPath, result);
    return result;
  }

  const NPM_CLI_JS = NODE_REAL ? path.resolve(path.dirname(NODE_REAL), '..', 'lib', 'node_modules', 'npm', 'bin', 'npm-cli.js') : '';
  const NPX_CLI_JS = NODE_REAL ? path.resolve(path.dirname(NODE_REAL), '..', 'lib', 'node_modules', 'npm', 'bin', 'npx-cli.js') : '';
  const RUNTIME_BASH_SHIM = RUNTIME_DIR ? path.join(RUNTIME_DIR, 'bin', 'bash') : '';

  function resolveBareShell(shellOpt) {
    if (!shellOpt || shellOpt === true || shellOpt === '/bin/sh' || shellOpt === '/usr/bin/sh' || shellOpt === 'sh') {
      return '/system/bin/sh';
    }
    if (ROOTFS && (shellOpt === path.join(ROOTFS, 'bin', 'sh') || shellOpt === path.join(ROOTFS, 'usr', 'bin', 'sh'))) {
      return '/system/bin/sh';
    }
    if (shellOpt === '/bin/bash' || shellOpt === '/usr/bin/bash' || shellOpt === 'bash'
        || (ROOTFS && (shellOpt === path.join(ROOTFS, 'bin', 'bash') || shellOpt === path.join(ROOTFS, 'usr', 'bin', 'bash')))) {
      if (RUNTIME_BASH_SHIM && origFsExistsSync(RUNTIME_BASH_SHIM)) {
        return RUNTIME_BASH_SHIM;
      }
      return '/system/bin/sh';
    }
    return rewriteContainerPath(shellOpt);
  }

  function normalizeExecOptions(options, forceShell) {
    let opts = options && typeof options === 'object' ? Object.assign({}, options) : (forceShell ? {} : options);
    if (opts && typeof opts === 'object') {
      if (typeof opts.cwd === 'string') {
        opts.cwd = rewriteContainerPath(opts.cwd);
      } else if (opts.cwd instanceof URL && opts.cwd.protocol === 'file:') {
        try {
          opts.cwd = rewriteContainerPath(fileURLToPath(opts.cwd));
        } catch (_e) { /* keep original */ }
      }
      if (forceShell || opts.shell) {
        opts.shell = resolveBareShell(opts.shell || true);
      }
    }
    return opts;
  }

  function resolveExecTarget(cmd, args, options) {
    if (typeof cmd !== 'string' || !ROOTFS) return { cmd, args, options };
    const safeArgs = Array.isArray(args) ? args.slice() : [];
    const opts = normalizeExecOptions(options, false);

    // If options.shell is truthy, Node runs cmd inside the normalized executable shell
    if (opts && opts.shell) {
      return { cmd: rewriteShellCommand(cmd), args: safeArgs, options: opts };
    }

    if (cmd === '/bin/sh' || cmd === '/usr/bin/sh' || cmd === 'sh') {
      return { cmd: '/system/bin/sh', args: safeArgs, options: opts };
    }
    if (cmd === '/bin/bash' || cmd === '/usr/bin/bash' || cmd === 'bash') {
      if (LD_SO && LIB_DIR && BASH_REAL) {
        const w = wrapGlibcExec(BASH_REAL, safeArgs);
        return { cmd: w.cmd, args: w.args, options: opts };
      }
    }
    if (cmd === 'node' || cmd === '/usr/bin/node' || cmd === '/usr/local/bin/node' || (NODE_REAL && cmd === NODE_REAL)) {
      if (LD_SO && LIB_DIR && NODE_REAL) {
        const w = wrapGlibcExec(NODE_REAL, safeArgs);
        return { cmd: w.cmd, args: w.args, options: opts };
      }
    }
    // Critical: when Node is launched via ld-linux-aarch64.so.1 or tdsh-loader, rewrite self-reexec cleanly.
    if (LOADER_BIN && cmd === LOADER_BIN && safeArgs[0] !== '--tdsh-interp' && LD_SO && LIB_DIR && NODE_REAL) {
      const w = wrapGlibcExec(NODE_REAL, safeArgs);
      return { cmd: w.cmd, args: w.args, options: opts };
    }
    if (LD_SO && cmd === LD_SO && safeArgs[0] !== '--library-path' && LIB_DIR && NODE_REAL) {
      const w = wrapGlibcExec(NODE_REAL, safeArgs);
      return { cmd: w.cmd, args: w.args, options: opts };
    }
    if (cmd === '/usr/bin/env' || cmd === '/bin/env') {
      const prog = safeArgs[0];
      if (prog === 'node' && LD_SO && LIB_DIR && NODE_REAL) {
        const w = wrapGlibcExec(NODE_REAL, safeArgs.slice(1));
        return { cmd: w.cmd, args: w.args, options: opts };
      }
      if (prog === 'bash' && LD_SO && LIB_DIR && BASH_REAL) {
        const w = wrapGlibcExec(BASH_REAL, safeArgs.slice(1));
        return { cmd: w.cmd, args: w.args, options: opts };
      }
      if (prog === 'sh') {
        return { cmd: '/system/bin/sh', args: safeArgs.slice(1), options: opts };
      }
      return { cmd: '/system/bin/env', args: safeArgs, options: opts };
    }
    if ((cmd === 'npm' || cmd === '/usr/local/bin/npm' || cmd === '/usr/bin/npm' || cmd.endsWith('/npm')) && LD_SO && LIB_DIR && NODE_REAL && NPM_CLI_JS) {
      try {
        if (origFsStatSync(NPM_CLI_JS).isFile()) {
          const w = wrapGlibcExec(NODE_REAL, [NPM_CLI_JS, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
      } catch (_e) {}
    }
    if ((cmd === 'npx' || cmd === '/usr/local/bin/npx' || cmd === '/usr/bin/npx' || cmd.endsWith('/npx')) && LD_SO && LIB_DIR && NODE_REAL && NPX_CLI_JS) {
      try {
        if (origFsStatSync(NPX_CLI_JS).isFile()) {
          const w = wrapGlibcExec(NODE_REAL, [NPX_CLI_JS, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
      } catch (_e) {}
    }
    if ((cmd === 'pnpm' || cmd === '/usr/local/bin/pnpm' || cmd === '/usr/bin/pnpm' || cmd.endsWith('/pnpm')) && LD_SO && LIB_DIR && NODE_REAL && PNPM_CJS) {
      try {
        if (origFsStatSync(PNPM_CJS).isFile()) {
          const w = wrapGlibcExec(NODE_REAL, [PNPM_CJS, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
      } catch (_e) {}
    }
    if ((cmd === 'pnpx' || cmd === '/usr/local/bin/pnpx' || cmd === '/usr/bin/pnpx' || cmd.endsWith('/pnpx')) && LD_SO && LIB_DIR && NODE_REAL && PNPX_CJS) {
      try {
        if (origFsStatSync(PNPX_CJS).isFile()) {
          const w = wrapGlibcExec(NODE_REAL, [PNPX_CJS, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
      } catch (_e) {}
    }
    if (cmd.startsWith('/')) {
      const mappedCmd = rewriteContainerPath(cmd);
      if (needsGlibcLoader(mappedCmd)) {
        const w = wrapGlibcExec(mappedCmd, safeArgs);
        return { cmd: w.cmd, args: w.args, options: opts };
      }
      const sb = inspectShebang(mappedCmd);
      if (sb) {
        if ((sb.kind === 'node' || (sb.kind === 'env' && sb.prog === 'node')) && LD_SO && LIB_DIR && NODE_REAL) {
          const w = wrapGlibcExec(NODE_REAL, [...sb.extra, mappedCmd, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
        if ((sb.kind === 'bash' || (sb.kind === 'env' && sb.prog === 'bash')) && LD_SO && LIB_DIR && BASH_REAL) {
          const w = wrapGlibcExec(BASH_REAL, [...sb.extra, mappedCmd, ...safeArgs]);
          return { cmd: w.cmd, args: w.args, options: opts };
        }
        if (sb.kind === 'sh' || (sb.kind === 'env' && sb.prog === 'sh')) {
          return { cmd: '/system/bin/sh', args: [...sb.extra, mappedCmd, ...safeArgs], options: opts };
        }
        if (sb.kind === 'env' && sb.prog) {
          return { cmd: '/system/bin/env', args: [sb.prog, ...sb.extra, mappedCmd, ...safeArgs], options: opts };
        }
      }
      if (mappedCmd !== cmd) {
        return { cmd: mappedCmd, args: safeArgs, options: opts };
      }
    }
    return { cmd, args: safeArgs, options: opts };
  }

  const origSpawn = childProcess.spawn.bind(childProcess);
  const origSpawnSync = childProcess.spawnSync.bind(childProcess);
  const origExecFile = childProcess.execFile.bind(childProcess);
  const origExecFileSync = childProcess.execFileSync.bind(childProcess);
  const origExec = childProcess.exec.bind(childProcess);
  const origExecSync = childProcess.execSync.bind(childProcess);
  const origFork = childProcess.fork.bind(childProcess);

  childProcess.spawn = function wrappedSpawn(cmd, args, options) {
    if (args && !Array.isArray(args)) {
      options = args;
      args = [];
    }
    const r = resolveExecTarget(cmd, args, options);
    return origSpawn(r.cmd, r.args, r.options);
  };

  childProcess.spawnSync = function wrappedSpawnSync(cmd, args, options) {
    if (args && !Array.isArray(args)) {
      options = args;
      args = [];
    }
    const r = resolveExecTarget(cmd, args, options);
    return origSpawnSync(r.cmd, r.args, r.options);
  };

  childProcess.execFile = function wrappedExecFile(file, args, options, callback) {
    let a = args, o = options, cb = callback;
    if (typeof a === 'function') { cb = a; a = []; o = undefined; }
    else if (a && !Array.isArray(a)) { cb = o; o = a; a = []; }
    else if (typeof o === 'function') { cb = o; o = undefined; }
    const r = resolveExecTarget(file, a, o);
    return cb ? origExecFile(r.cmd, r.args, r.options, cb) : origExecFile(r.cmd, r.args, r.options);
  };

  childProcess.execFileSync = function wrappedExecFileSync(file, args, options) {
    if (args && !Array.isArray(args)) { options = args; args = []; }
    const r = resolveExecTarget(file, args, options);
    return origExecFileSync(r.cmd, r.args, r.options);
  };

  function rewriteShellCommand(command) {
    if (typeof command !== 'string' || !command) return command;
    let out = command;
    if (TOKEN_FILE && out.includes('/run/dsh-phone/token')) {
      out = out.replace(/\/run\/dsh-phone\/token/g, TOKEN_FILE);
    }
    if (BRIDGE_PORT !== 3099 && out.includes(':3099')) {
      out = out.replace(/(127\.0\.0\.1|localhost):3099\b/g, '$1:' + BRIDGE_PORT);
    }
    if (SHARED_DIR && SHARED_DIR !== '/sdcard/.dsh-phone' && out.includes('/sdcard/.dsh-phone')) {
      out = out.replace(/\/sdcard\/\.dsh-phone/g, SHARED_DIR);
    }
    return out;
  }

  childProcess.exec = function wrappedExec(command, options, callback) {
    let o = options, cb = callback;
    if (typeof o === 'function') { cb = o; o = {}; }
    const nextOpts = normalizeExecOptions(o || {}, true);
    const cmdStr = rewriteShellCommand(command);
    return cb ? origExec(cmdStr, nextOpts, cb) : origExec(cmdStr, nextOpts);
  };

  childProcess.execSync = function wrappedExecSync(command, options) {
    const nextOpts = normalizeExecOptions(options || {}, true);
    return origExecSync(rewriteShellCommand(command), nextOpts);
  };

  childProcess.fork = function wrappedFork(modulePath, args, options) {
    let a = args, o = options;
    if (a && !Array.isArray(a)) { o = a; a = []; }
    const nextOpts = normalizeExecOptions(o || {}, false) || {};
    const mappedModulePath = typeof modulePath === 'string' ? rewriteContainerPath(modulePath) : modulePath;
    if (LD_SO && LIB_DIR && NODE_REAL) {
      if (!nextOpts.execPath || nextOpts.execPath === NODE_REAL || nextOpts.execPath === LD_SO || (LOADER_BIN && nextOpts.execPath === LOADER_BIN)) {
        const curArgv = Array.isArray(nextOpts.execArgv) ? nextOpts.execArgv : (process.execArgv || []);
        if (LOADER_BIN) {
          nextOpts.execPath = LOADER_BIN;
          if (curArgv[0] !== '--tdsh-interp') {
            nextOpts.execArgv = ['--tdsh-interp', LD_SO, '--tdsh-lib-dir', LIB_DIR, '--', NODE_REAL, ...curArgv];
          }
        } else {
          nextOpts.execPath = LD_SO;
          if (curArgv[0] !== '--library-path') {
            nextOpts.execArgv = ['--library-path', LIB_DIR, NODE_REAL, ...curArgv];
          }
        }
      }
    }
    return origFork(mappedModulePath, a || [], nextOpts);
  };
}

// ============================================================================
// MODULE 2: DUAL-STACK DNS COMPAT + ANDROID LIVE DNS + HOST /net/resolve
// ============================================================================
(function initDnsCompat() {
  const DNS_MARKER = Symbol.for('tdsh.dns.compat');
  if (dns[DNS_MARKER]) return;

  const mode = (process.env.TDSH_DNS_MODE || 'auto').toLowerCase(); // 'auto' | 'ipv4' | 'native'
  if (mode === 'native' && !IS_BARE) return;

  const origLookup = dns.lookup.bind(dns);
  const origLookupPromise = dns.promises.lookup.bind(dns.promises);
  const hostFallbackEnabled = process.env.TDSH_DNS_HOST_FALLBACK !== '0';

  const FALLBACK_SERVERS = ['223.5.5.5', '119.29.29.29', '1.1.1.1', '8.8.8.8'];
  let cachedServers = null;
  let cachedServersAt = 0;

  function isUsableDnsServer(ip) {
    const ver = net.isIP(ip);
    if (ver === 4) {
      if (ip === '0.0.0.0' || ip.startsWith('127.') || ip.startsWith('169.254.')) return false;
      return true;
    }
    if (ver === 6) {
      const low = ip.toLowerCase();
      if (low === '::' || low === '::1' || /^fe[89ab][0-9a-f]:/.test(low)) return false;
      return true;
    }
    return false;
  }

  function loadDnsServers() {
    const now = Date.now();
    if (cachedServers && now - cachedServersAt < 5000) return cachedServers;
    const list = [];
    const seen = new Set();
    const push = (ip) => {
      if (!ip) return;
      const clean = ip.trim().replace(/%.*$/, '');
      if (!clean || seen.has(clean)) return;
      if (isUsableDnsServer(clean)) {
        seen.add(clean);
        list.push(clean);
      }
    };
    // 1) Read live Android DNS servers written by NetworkEpochMonitor
    if (RESOLV_FILE) {
      try {
        const txt = origFsReadFileSync(RESOLV_FILE, 'utf8');
        for (const line of txt.split(/\r?\n/)) {
          const m = /^\s*nameserver\s+(\S+)/.exec(line);
          if (m) push(m[1]);
        }
      } catch (_e) {}
    }
    // 2) Env override
    if (process.env.TDSH_DNS_SERVERS) {
      for (const s of process.env.TDSH_DNS_SERVERS.split(/[,\s]+/)) push(s);
    }
    // 3) Reliable public fallbacks
    for (const s of FALLBACK_SERVERS) push(s);
    cachedServers = list.slice(0, 6);
    cachedServersAt = now;
    return cachedServers;
  }

  function familyOf(options) {
    const v = typeof options === 'number' ? options : options && options.family;
    if (v === 'IPv4' || v === 4) return 4;
    if (v === 'IPv6' || v === 6) return 6;
    return 0;
  }

  function shapeResult(list, options) {
    const order = options && typeof options === 'object' ? options.order : undefined;
    let sorted = list;
    if (order === 'ipv6first') {
      sorted = [...list].sort((a, b) => b.family - a.family);
    } else if (order !== 'verbatim') {
      sorted = [...list].sort((a, b) => a.family - b.family); // IPv4 first
    }
    const all = options && typeof options === 'object' && options.all;
    return all ? sorted.map((x) => ({ address: x.address, family: x.family })) : { address: sorted[0].address, family: sorted[0].family };
  }

  // Quick loopback / IP literal fast path
  function fastLiteralOrLocal(hostname, options) {
    if (typeof hostname !== 'string') return null;
    const h = hostname.trim().toLowerCase();
    const ipVer = net.isIP(h);
    if (ipVer === 4 || ipVer === 6) {
      return shapeResult([{ address: h, family: ipVer }], options);
    }
    if (h === 'localhost' || h === 'localhost.' || h.endsWith('.localhost')) {
      const fam = familyOf(options);
      const list = fam === 6
        ? [{ address: '::1', family: 6 }]
        : fam === 4
          ? [{ address: '127.0.0.1', family: 4 }]
          : [{ address: '127.0.0.1', family: 4 }, { address: '::1', family: 6 }];
      return shapeResult(list, options);
    }
    return null;
  }

  // Direct c-ares UDP/TCP resolution against Android's live DNS servers (no /etc/resolv.conf required!)
  const positiveCache = new Map(); // key -> { list, expiresAt }
  const CACHE_TTL_MS = 30000;

  async function caresResolve(hostname, wantFamily) {
    const key = hostname.toLowerCase() + '|' + wantFamily;
    const hit = positiveCache.get(key);
    if (hit && hit.expiresAt > Date.now()) return hit.list;

    const resolver = new dns.promises.Resolver({ timeout: 2000, tries: 1 });
    resolver.setServers(loadDnsServers());
    const out = [];

    const want4 = wantFamily === 0 || wantFamily === 4;
    const want6 = wantFamily === 0 || wantFamily === 6;

    const tasks = [];
    if (want4) {
      tasks.push(
        resolver.resolve4(hostname).then((ips) => {
          for (const a of ips) out.push({ address: a, family: 4 });
        }).catch(() => {})
      );
    }
    if (want6 && mode !== 'ipv4') {
      tasks.push(
        resolver.resolve6(hostname).then((ips) => {
          for (const a of ips) out.push({ address: a, family: 6 });
        }).catch(() => {})
      );
    }
    await Promise.all(tasks);
    if (out.length > 0) {
      if (positiveCache.size > 256) positiveCache.clear();
      positiveCache.set(key, { list: out, expiresAt: Date.now() + CACHE_TTL_MS });
      return out;
    }
    return null;
  }

  // Host Android system resolver fallback via PhoneBridge /net/resolve (supports Private DNS / VPN / DNS64)
  const inflightHost = new Map();
  const negativeHost = new Map();
  let activeHost = 0;

  function readBridgeToken() {
    const candidates = [TOKEN_FILE, '/run/dsh-phone/token'].filter(Boolean);
    for (const p of candidates) {
      try {
        const t = origFsReadFileSync(p, 'utf8').trim();
        if (t) return t;
      } catch (_e) {}
    }
    return '';
  }

  function askHostResolve(hostname, family) {
    return new Promise((resolve) => {
      let settled = false;
      const done = (v) => { if (!settled) { settled = true; resolve(v); } };
      try {
        const token = readBridgeToken();
        if (!token) return done(null);
        const req = origHttpGet({
          host: '127.0.0.1',
          port: BRIDGE_PORT,
          agent: false,
          timeout: 5000,
          path: '/net/resolve?token=' + encodeURIComponent(token)
            + '&host=' + encodeURIComponent(hostname)
            + '&family=' + family,
        }, (res) => {
          let body = '';
          res.setEncoding('utf8');
          res.on('data', (chunk) => {
            if (body.length + chunk.length > 16384) { req.destroy(); done(null); }
            else body += chunk;
          });
          res.on('end', () => {
            if (res.statusCode !== 200) return done(null);
            const out = [];
            for (const line of body.split(/\r?\n/)) {
              const m = /^([46])\s+(\S+)$/.exec(line.trim());
              if (!m) continue;
              const fam = Number(m[1]);
              const addr = m[2];
              if (net.isIP(addr) === fam) out.push({ address: addr, family: fam });
            }
            done(out.length ? out : null);
          });
          res.on('error', () => done(null));
        });
        req.on('timeout', () => { req.destroy(); done(null); });
        req.on('error', () => done(null));
      } catch (_e) {
        done(null);
      }
    });
  }

  function hostResolve(hostname, family) {
    if (!hostFallbackEnabled) return Promise.resolve(null);
    const h = hostname.toLowerCase().replace(/\.$/, '');
    if (!h || h.length > 253 || !h.includes('.') || h === 'localhost' || h.endsWith('.localhost')) {
      return Promise.resolve(null);
    }
    const key = h + '|' + family;
    const negUntil = negativeHost.get(key);
    if (negUntil && negUntil > Date.now()) return Promise.resolve(null);
    if (inflightHost.has(key)) return inflightHost.get(key);
    if (activeHost >= 16) return Promise.resolve(null);
    activeHost++;
    const p = askHostResolve(h, family).then((res) => {
      activeHost--;
      inflightHost.delete(key);
      if (res) {
        negativeHost.delete(key);
        if (positiveCache.size > 256) positiveCache.clear();
        positiveCache.set(key, { list: res, expiresAt: Date.now() + CACHE_TTL_MS });
      } else {
        negativeHost.set(key, Date.now() + 5000);
      }
      return res;
    });
    inflightHost.set(key, p);
    return p;
  }

  // Expose cache invalidation for Module 3 when default network changes (Wi-Fi <-> 5G / VPN switch)
  globalThis[Symbol.for('tdsh.dns.clearCache')] = function clearDnsCaches() {
    positiveCache.clear();
    negativeHost.clear();
    cachedServers = null;
    cachedServersAt = 0;
  };

  const isTransientErr = (err) => err && (err.code === 'EAI_AGAIN' || err.code === 'EAI_FAIL' || err.code === 'ENOTFOUND');

  async function lookupPromise(hostname, options) {
    if (typeof hostname !== 'string' || !hostname) {
      return origLookupPromise(hostname, options);
    }
    const fast = fastLiteralOrLocal(hostname, options);
    if (fast) return fast;

    const reqFam = familyOf(options);
    const effFam = (mode === 'ipv4' && reqFam === 0) ? 4 : reqFam;

    // On bare Android, glibc getaddrinfo cannot read /etc/resolv.conf.
    // Prefer positiveCache -> Android host netd (/net/resolve: supports Private DNS / VPN / Clash / DNS64 in ~2-20ms)
    // -> direct c-ares UDP/TCP -> native getaddrinfo fallback.
    if (IS_BARE) {
      const key = hostname.toLowerCase().replace(/\.$/, '') + '|' + effFam;
      const hit = positiveCache.get(key);
      if (hit && hit.expiresAt > Date.now()) return shapeResult(hit.list, options);

      const hostRes = await hostResolve(hostname, effFam);
      if (hostRes) return shapeResult(hostRes, options);
      const cares = await caresResolve(hostname, effFam);
      if (cares) return shapeResult(cares, options);
      // Last resort: try native getaddrinfo in case /etc/hosts or NSS has it
      return origLookupPromise(hostname, effFam === 4 ? Object.assign({}, typeof options === 'object' ? options : {}, { family: 4 }) : options);
    }

    // Standard container mode: native first -> IPv4 retry on AAAA failure -> host bridge fallback
    const firstOpts = (mode === 'ipv4' && reqFam === 0)
      ? Object.assign({}, typeof options === 'object' ? options : {}, { family: 4 })
      : options;
    let firstErr;
    try {
      return await origLookupPromise(hostname, firstOpts);
    } catch (err) {
      firstErr = err;
      if (reqFam === 0 && mode === 'auto' && isTransientErr(err)) {
        try {
          return await origLookupPromise(hostname, Object.assign({}, typeof options === 'object' ? options : {}, { family: 4 }));
        } catch (_e2) {}
      }
    }
    if (isTransientErr(firstErr)) {
      const hostRes = await hostResolve(hostname, effFam);
      if (hostRes) return shapeResult(hostRes, options);
    }
    throw firstErr;
  }

  function lookup(hostname, options, callback) {
    if (typeof options === 'function') { callback = options; options = undefined; }
    if (typeof callback !== 'function') return origLookup(hostname, options, callback);
    lookupPromise(hostname, options).then(
      (res) => {
        if (options && typeof options === 'object' && options.all) callback(null, res);
        else callback(null, res.address, res.family);
      },
      (err) => callback(err)
    );
  }

  Object.defineProperty(lookup, promisify.custom, { value: lookupPromise });
  dns.lookup = lookup;
  dns.promises.lookup = lookupPromise;
  Object.defineProperty(dns, DNS_MARKER, { value: true });
})();

// ============================================================================
// MODULE 3: NETWORK-SWITCH ZOMBIE SOCKET RECYCLER (undici diagnostics_channel)
// ============================================================================
(function initNetEpochRecycler() {
  if (process.env.TDSH_NET_EPOCH === '0') return;
  const EPOCH_FILE = process.env.TDSH_NET_EPOCH_FILE || (ROOTFS ? path.join(ROOTFS, 'run', 'dsh-network', 'epoch') : '/run/dsh-network/epoch');
  const rawGrace = parseInt(process.env.TDSH_NET_EPOCH_GRACE_MS || '20000', 10);
  const GRACE_MS = (rawGrace >= 1000 && rawGrace <= 120000) ? rawGrace : 20000;
  const TEST_LOOPBACK = process.env.TDSH_NET_EPOCH_TEST_LOOPBACK === '1';

  const tracked = new Map(); // socket -> { inFlight, graceTimer, bytesAtSwitch }
  const reqToSocket = new WeakMap();
  let baselineEpoch = null;
  let pollTimer = null;

  function isLoopbackHost(host) {
    if (TEST_LOOPBACK) return false;
    if (!host) return false;
    const h = String(host).toLowerCase().replace(/^\[|\]$/g, '');
    return h === 'localhost' || h === '::1' || h === '0:0:0:0:0:0:0:1' || h.startsWith('127.');
  }

  function readEpochSafe() {
    try {
      const flags = fs.constants.O_RDONLY
        | (fs.constants.O_NOFOLLOW || 0)
        | (fs.constants.O_NONBLOCK || 0);
      const fd = origFsOpenSync(EPOCH_FILE, flags);
      try {
        const st = fs.fstatSync(fd);
        if (!st.isFile() || st.size <= 0 || st.size > 64) return null;
        const buf = Buffer.alloc(st.size);
        const n = origFsReadSync(fd, buf, 0, st.size, 0);
        const text = buf.slice(0, n).toString('ascii').trim();
        if (!/^[0-9a-zA-Z._-]{1,64}$/.test(text)) return null;
        return text;
      } finally {
        origFsCloseSync(fd);
      }
    } catch (_e) {
      return null;
    }
  }

  function makeNetChangedError() {
    const err = new Error('Default network changed; recycling stale upstream connection');
    err.code = 'TDSH_NETWORK_CHANGED';
    return err;
  }

  function cleanupSocket(sock) {
    const info = tracked.get(sock);
    if (!info) return;
    if (info.graceTimer) clearTimeout(info.graceTimer);
    tracked.delete(sock);
    if (tracked.size === 0 && pollTimer) {
      clearInterval(pollTimer);
      pollTimer = null;
    }
  }

  function onEpochChanged() {
    try {
      const clearDns = globalThis[Symbol.for('tdsh.dns.clearCache')];
      if (typeof clearDns === 'function') clearDns();
    } catch (_e) {}
    let closedIdle = 0;
    for (const [sock, info] of Array.from(tracked.entries())) {
      if (sock.destroyed) {
        cleanupSocket(sock);
        continue;
      }
      if (info.inFlight <= 0) {
        closedIdle++;
        cleanupSocket(sock);
        try { sock.destroy(makeNetChangedError()); } catch (_e) {}
      } else if (!info.graceTimer) {
        info.bytesAtSwitch = sock.bytesRead || 0;
        info.graceTimer = setTimeout(() => {
          info.graceTimer = null;
          if (!tracked.has(sock) || sock.destroyed) return;
          if (info.inFlight > 0 && (sock.bytesRead || 0) === info.bytesAtSwitch) {
            cleanupSocket(sock);
            try { sock.destroy(makeNetChangedError()); } catch (_e) {}
            try {
              process.stderr.write('[tdsh-net] default network changed; closed 1 stalled upstream connection(s)\n');
            } catch (_e) {}
          }
        }, GRACE_MS);
        if (typeof info.graceTimer.unref === 'function') info.graceTimer.unref();
      }
    }
    if (closedIdle > 0) {
      try {
        process.stderr.write('[tdsh-net] default network changed; closed ' + closedIdle + ' idle upstream connection(s)\n');
      } catch (_e) {}
    }
  }

  function checkEpoch() {
    const cur = readEpochSafe();
    if (!cur) return;
    if (baselineEpoch === null) {
      baselineEpoch = cur;
      return;
    }
    if (cur !== baselineEpoch) {
      baselineEpoch = cur;
      onEpochChanged();
    }
  }

  function ensurePoller() {
    if (pollTimer || tracked.size === 0) return;
    // Capture initial baseline before first switch
    if (baselineEpoch === null) baselineEpoch = readEpochSafe();
    pollTimer = setInterval(checkEpoch, 2000);
    if (typeof pollTimer.unref === 'function') pollTimer.unref();
  }

  try {
    diagnosticsChannel.subscribe('undici:client:connected', (msg) => {
      try {
        const sock = msg && msg.socket;
        const cp = msg && msg.connectParams;
        if (!sock || sock.destroyed) return;
        const host = (cp && (cp.hostname || cp.host)) || sock.remoteAddress || '';
        if (isLoopbackHost(host) || isLoopbackHost(sock.remoteAddress)) return;
        if (!tracked.has(sock)) {
          tracked.set(sock, { inFlight: 0, graceTimer: null, bytesAtSwitch: 0 });
          sock.once('close', () => cleanupSocket(sock));
          ensurePoller();
        }
      } catch (_e) {}
    });

    diagnosticsChannel.subscribe('undici:client:sendHeaders', (msg) => {
      try {
        const sock = msg && msg.socket;
        const req = msg && msg.request;
        const info = sock && tracked.get(sock);
        if (!info) return;
        info.inFlight++;
        if (req) reqToSocket.set(req, sock);
      } catch (_e) {}
    });

    const onReqDone = (msg) => {
      try {
        const req = msg && msg.request;
        const sock = req && reqToSocket.get(req);
        if (!sock) return;
        reqToSocket.delete(req);
        const info = tracked.get(sock);
        if (!info) return;
        info.inFlight = Math.max(0, info.inFlight - 1);
        if (info.inFlight === 0 && info.graceTimer) {
          clearTimeout(info.graceTimer);
          info.graceTimer = null;
        }
      } catch (_e) {}
    };

    diagnosticsChannel.subscribe('undici:request:trailers', onReqDone);
    diagnosticsChannel.subscribe('undici:request:error', onReqDone);
  } catch (_e) {}
})();

// Official DSH Messages only. Install before the su HUD tee so both readers
// see the same text. Never interpret model text as a tool or replay a request.
(function guardMessages() {
  if (typeof globalThis.fetch !== 'function' || typeof TransformStream !== 'function') return;
  const send = globalThis.fetch.bind(globalThis);
  const endpoint = 'https://api.deepseek.com/anthropic/v1/messages';
  const notice = '这段工具请求被模型写成了普通文字，其中的命令未执行。请发送“继续”，让模型重新调用工具。';
  const recovery = 'The previous tool request was emitted as text and did not run. Use the provided tool interface for calls, never print call markup.';
  const opens = ['<|DSML|tool_calls>', '<||DSML||tool_calls>'];
  const close = /<\\?\/[|｜]{1,2}DSML[|｜]{1,2}tool_calls>/;
  // Only a block beginning with both protocol tags qualifies. Fenced code,
  // quoted examples, thinking, tool inputs and tool results stay untouched.
  function classify(text) {
    const start = text.slice(0, 384).trimStart().replace(/｜/g, '|');
    for (const open of opens) {
      const head = open.replace('tool_calls>', 'invoke');
      if (open.startsWith(start)) return 'pending';
      if (!start.startsWith(open)) continue;
      const call = start.slice(open.length).trimStart();
      if (head.startsWith(call)) return 'pending';
      if (!call.startsWith(head)) return 'plain';
      const attr = call.slice(head.length).trimStart();
      if ('name='.startsWith(attr)) return 'pending';
      return /^name=["']/.test(attr) ? 'leak' : 'plain';
    }
    return 'plain';
  }

  // Repair only the outgoing copy of old failed assistant turns. Do not edit
  // the local transcript, the system prompt, user input or structured calls.
  function prepare(init) {
    if (!init || init.method !== 'POST' || typeof init.body !== 'string' ||
        !Object.hasOwn(init.headers || {}, 'x-deepseek-harness-user-id') ||
        !init.body.includes('"tools":[{')) return null;
    // Normal requests may carry a long context or inline images. Avoid making
    // a second copy of those unless the transcript needs inspection.
    if (!init.body.includes('"stream":true')) return null;
    if (!init.body.includes('DSML') && !init.body.includes(notice) &&
        !init.body.includes('"tool_choice"')) return init;
    const body = JSON.parse(init.body);
    if (!body.stream || !body.tools?.length || body.tool_choice?.type === 'none' ||
        !Array.isArray(body.messages)) return null;
    const last = body.messages.findLast(m => m.role === 'user');
    if (last?.content?.some(b => b.type === 'text' && b.text.includes('DSML'))) return null;
    let changed = false;
    for (const message of body.messages) {
      if (message.role !== 'assistant' || !Array.isArray(message.content)) continue;
      for (const block of message.content) {
        if (block.type !== 'text' || typeof block.text !== 'string') continue;
        if (block.text === notice) {
          block.text = recovery;
          changed = true;
        } else if (classify(block.text) === 'leak') {
          const end = close.exec(block.text);
          if (!end || block.text.slice(end.index + end[0].length).trim()) continue;
          block.text = recovery;
          changed = true;
        }
      }
    }
    return changed ? { ...init, body: JSON.stringify(body) } : init;
  }

  function filter(body) {
    const states = new Map();
    // Keep only a possible opening prefix for each text block. Emit an empty
    // delta while undecided so the adapter's idle watchdog still sees activity.
    function inspect(event) {
      const i = event.index;
      if (event.type === 'content_block_start' && event.content_block?.type === 'text') {
        states.set(i, { prefix: '', dropping: false, tail: '' });
      }
      const state = states.get(i);
      if (!state) return;
      if (event.type === 'content_block_stop') {
        states.delete(i);
        return state.prefix;
      }
      const part = event.type === 'content_block_start' ? event.content_block :
        event.type === 'content_block_delta' && event.delta?.type === 'text_delta' ? event.delta : null;
      if (!part || typeof part.text !== 'string') return;
      let text = part.text;
      if (!state.dropping) {
        text = state.prefix + text;
        state.prefix = '';
        const kind = classify(text);
        if (kind === 'pending' && text.length < 384) {
          state.prefix = text;
          part.text = '';
          return;
        }
        if (kind !== 'leak') {
          states.delete(i);
          part.text = text;
          return;
        }
        state.dropping = true;
        part.text = notice;
      } else {
        part.text = '';
      }
      const scan = state.tail + text;
      const end = close.exec(scan);
      if (end) {
        part.text += scan.slice(end.index + end[0].length);
        states.delete(i);
      } else state.tail = scan.slice(-32);
    }

    let pending = '', skipLF = false, passthrough = false;
    const decoder = new TextDecoder();
    const encoder = new TextEncoder();
    function frame(raw) {
      if (!states.size && !raw.includes('content_block_start')) return raw;
      const lines = raw.split('\n');
      const data = lines.filter(line => line.startsWith('data:'));
      let event;
      try { event = JSON.parse(data.map(line => line.slice(5)).join('\n')); }
      catch (_) { return raw; } // Original adapter reports malformed frames.
      if (!event || !Number.isSafeInteger(event.index)) return raw;
      const part = event.content_block || event.delta;
      const previous = part?.text;
      const flush = inspect(event);
      if (flush) {
        const delta = { type: 'content_block_delta', index: event.index, delta: { type: 'text_delta', text: flush } };
        return 'event: content_block_delta\ndata: ' + JSON.stringify(delta) + '\n\n' + raw;
      }
      if (previous === part?.text) return raw;
      let written = false;
      return lines.flatMap(line => {
        if (!line.startsWith('data:')) return [line];
        if (written) return [];
        written = true;
        return ['data: ' + JSON.stringify(event)];
      }).join('\n');
    }

    return body.pipeThrough(new TransformStream({
      transform(bytes, controller) {
        if (passthrough) return controller.enqueue(bytes);
        let chunk = decoder.decode(bytes, { stream: true });
        if (!chunk) return;
        if (skipLF && chunk.startsWith('\n')) chunk = chunk.slice(1);
        skipLF = chunk.endsWith('\r');
        const offset = Math.max(0, pending.length - 1);
        pending += chunk.replace(/\r\n?/g, '\n');
        let start = 0, end = pending.indexOf('\n\n', offset);
        while (end >= 0) {
          controller.enqueue(encoder.encode(frame(pending.slice(start, end + 2))));
          start = end + 2;
          end = pending.indexOf('\n\n', start);
        }
        pending = pending.slice(start);
        // Some gateways send single comment lines during long thinking pauses.
        // Forward them immediately for the DSH idle watchdog.
        if (pending.startsWith(':')) {
          const comments = /^(?::[^\n]*\n)+/.exec(pending);
          if (comments) {
            controller.enqueue(encoder.encode(comments[0]));
            pending = pending.slice(comments[0].length);
          }
        }
        // Leave oversized or unterminated frames to the original adapter.
        if (pending.length > 1024 * 1024) {
          controller.enqueue(encoder.encode(pending + decoder.decode()));
          pending = '';
          states.clear();
          passthrough = true;
        }
      },
      flush(controller) {
        const rest = pending + decoder.decode();
        if (rest) controller.enqueue(encoder.encode(rest));
      }
    }));
  }

  globalThis.fetch = async function tdshMessages(input, init) {
    if (input !== endpoint) return send(input, init);
    let prepared;
    try { prepared = prepare(init); } catch (_) { /* Unknown request shape: pass through. */ }
    if (!prepared) return send(input, init);
    const response = await send(input, prepared);
    if (!response.ok || !response.body || !/^text\/event-stream\b/i.test(response.headers.get('content-type'))) return response;
    const headers = new Headers(response.headers);
    headers.delete('content-length');
    headers.delete('content-encoding');
    return new Response(filter(response.body), { status: response.status, statusText: response.statusText, headers });
  };
})();


// ============================================================================
// MODULE 4: FETCH BRIDGE REDIRECT + PASSIVE DSH THINKING STREAM TAP (All Modes)
// ============================================================================
(function initFetchAndThinkingTap() {
  if (typeof globalThis.fetch !== 'function') return;
  const TAP_MARKER = Symbol.for('tdsh.su.fetch.tap.v1');
  if (globalThis[TAP_MARKER]) return;
  globalThis[TAP_MARKER] = true;

  const origFetch = globalThis.fetch.bind(globalThis);
  let turnSeq = 0;
  const activeStreamTurns = new Set();

  function readBridgeTokenQuick() {
    const cands = [TOKEN_FILE, ROOTFS ? path.join(ROOTFS, 'run', 'dsh-phone', 'token') : '', '/run/dsh-phone/token'].filter(Boolean);
    for (const p of cands) {
      try {
        const t = origFsReadFileSync(p, 'utf8').trim();
        if (t) return t;
      } catch (_e) {}
    }
    return '';
  }

  function postThinkingToBridge(payload) {
    try {
      const tok = readBridgeTokenQuick();
      if (!tok) return;
      const body = Buffer.from(JSON.stringify(payload), 'utf8');
      const req = origHttpRequest({
        host: '127.0.0.1',
        port: BRIDGE_PORT,
        method: 'POST',
        agent: false,
        timeout: 2000,
        path: '/thinking?token=' + encodeURIComponent(tok),
        headers: {
          'Content-Type': 'application/json; charset=utf-8',
          'Content-Length': body.length,
        },
      }, (res) => {
        res.resume();
      });
      req.on('error', () => {});
      req.on('timeout', () => { try { req.destroy(); } catch (_e) {} });
      req.end(body);
    } catch (_e) {}
  }

  // 启动后发送一次轻量 ready 握手，告知宿主当前进程已具备精确后端流观测能力（避免靠 CPU/stdout 猜状态）
  try {
    const readyTimer = setTimeout(() => {
      try {
        if (readBridgeTokenQuick()) {
          postThinkingToBridge({ turnId: '', phase: 'ready', tool: '', thinking: '', reply: '' });
        }
      } catch (_e) {}
    }, 300);
    if (readyTimer && typeof readyTimer.unref === 'function') readyTimer.unref();
  } catch (_e) {}

  function rewriteFetchUrl(input) {
    if (!IS_BARE || BRIDGE_PORT === 3099) return input;
    try {
      if (typeof input === 'string' && /^https?:\/\/(127\.0\.0\.1|localhost):3099(\/|\?|$)/.test(input)) {
        return input.replace(':3099', ':' + BRIDGE_PORT);
      }
      if (input instanceof URL && (input.hostname === '127.0.0.1' || input.hostname === 'localhost') && String(input.port) === '3099') {
        const u = new URL(input.href);
        u.port = String(BRIDGE_PORT);
        return u;
      }
    } catch (_e) {}
    return input;
  }

  function extractUrlString(input) {
    try {
      if (typeof input === 'string') return input;
      if (input instanceof URL) return input.href;
      if (input && typeof input.url === 'string') return input.url;
    } catch (_e) {}
    return '';
  }

  function extractMethod(input, init) {
    const m = (init && init.method) || (input && typeof input === 'object' && input.method) || 'GET';
    return String(m).toUpperCase();
  }

  function bodyExplicitlyNonStream(init) {
    try {
      const b = init && init.body;
      if (typeof b === 'string' && b.length > 0 && b.length < 262144) {
        if (/"stream"\s*:\s*false\b/i.test(b)) return true;
      }
    } catch (_e) {}
    return false;
  }

  function looksLikeLlmStreamReq(urlStr, method, init) {
    if (method !== 'POST') return false;
    if (!urlStr || /^https?:\/\/(127\.0\.0\.1|localhost):(3080|3088|3099|3199)\b/i.test(urlStr)) return false;
    // DSH 0.3.0 新增官方朗读(TTS)、语音转写(STT)、MCP SSE 与 LiveShare，绝不误判为模型思考流
    if (/\/(audio|tts|speech|transcrib|read-aloud|liveshare|mcp|count_tokens)(\/|\?|$)/i.test(urlStr)) return false;
    if (bodyExplicitlyNonStream(init)) return false;
    try {
      const h = init && init.headers;
      if (h) {
        if (typeof h.get === 'function') {
          const acc = String(h.get('accept') || '');
          if (acc.includes('text/event-stream')) return true;
        } else if (typeof h === 'object') {
          for (const k of Object.keys(h)) {
            if (k.toLowerCase() === 'accept' && String(h[k] || '').includes('text/event-stream')) return true;
          }
        }
      }
    } catch (_e) {}
    return /\/(messages|chat\/completions|responses)(\?|$)|:streamGenerateContent(\?|$)/i.test(urlStr);
  }

  function isAbortLikeError(err) {
    if (!err) return false;
    const name = String(err.name || '');
    const msg = String(err.message || '');
    return name === 'AbortError' || /abort|cancel/i.test(name) || /aborted|cancelled/i.test(msg);
  }

  async function consumeSseTap(stream, turnId) {
    const reader = stream.getReader();
    const decoder = new TextDecoder('utf-8');
    let pending = '';
    let phase = 'thinking';
    let tool = '';
    let thinkingBuf = '';
    let replyBuf = '';
    let lastStopReason = '';
    let sawToolCall = false;
    let sawTerminal = false;
    let aborted = false;
    let streamErrMsg = '';
    let lastPushAt = 0;
    let lastPushedPhase = '';

    const pushNow = (force) => {
      const now = Date.now();
      const phaseChanged = phase !== lastPushedPhase;
      if (!force && !phaseChanged && now - lastPushAt < 380) return;
      lastPushAt = now;
      lastPushedPhase = phase;
      postThinkingToBridge({
        turnId,
        phase,
        tool,
        thinking: thinkingBuf.slice(-900),
        reply: replyBuf.slice(-360),
      });
    };

    const handleJson = (obj) => {
      if (!obj || typeof obj !== 'object') return;
      // 1) Anthropic / DeepSeek Messages SSE
      if (obj.type === 'content_block_start' && obj.content_block) {
        const cb = obj.content_block;
        if (cb.type === 'thinking' || cb.type === 'reasoning') {
          phase = 'thinking';
          if (typeof cb.thinking === 'string' && cb.thinking) thinkingBuf += cb.thinking;
          pushNow(true);
        } else if (cb.type === 'tool_use') {
          phase = 'working';
          sawToolCall = true;
          tool = String(cb.name || cb.tool_name || '工具调用');
          pushNow(true);
        } else if (cb.type === 'text') {
          phase = 'answering';
          if (typeof cb.text === 'string' && cb.text) replyBuf += cb.text;
          pushNow(true);
        }
        return;
      }
      if (obj.type === 'content_block_delta' && obj.delta) {
        const d = obj.delta;
        if (d.type === 'thinking_delta' && typeof d.thinking === 'string') {
          phase = 'thinking';
          thinkingBuf += d.thinking;
          if (thinkingBuf.length > 2400) thinkingBuf = thinkingBuf.slice(-1600);
          pushNow(false);
        } else if (d.type === 'text_delta' && typeof d.text === 'string') {
          phase = 'answering';
          replyBuf += d.text;
          if (replyBuf.length > 1000) replyBuf = replyBuf.slice(-600);
          pushNow(false);
        } else if (d.type === 'input_json_delta') {
          phase = 'working';
          sawToolCall = true;
          pushNow(false);
        }
        return;
      }
      if (obj.type === 'message_delta' && obj.delta && obj.delta.stop_reason) {
        lastStopReason = String(obj.delta.stop_reason);
        return;
      }
      if (obj.type === 'message_stop') {
        sawTerminal = true;
        phase = (lastStopReason === 'tool_use') ? 'working' : 'done';
        pushNow(true);
        return;
      }
      if (obj.type === 'error') {
        sawTerminal = true;
        phase = 'error';
        const msg = (obj.error && obj.error.message) ? String(obj.error.message) : '模型响应异常';
        thinkingBuf = (thinkingBuf ? thinkingBuf + '\n' : '') + '⚠ ' + msg;
        pushNow(true);
        return;
      }

      // 2) OpenAI Responses API SSE (/v1/responses, ChatGPT / Codex)
      if (typeof obj.type === 'string' && obj.type.startsWith('response.')) {
        if (obj.type === 'response.reasoning_summary_text.delta' || obj.type === 'response.reasoning_text.delta') {
          phase = 'thinking';
          if (typeof obj.delta === 'string' && obj.delta) {
            thinkingBuf += obj.delta;
            if (thinkingBuf.length > 2400) thinkingBuf = thinkingBuf.slice(-1600);
          }
          pushNow(false);
          return;
        }
        if (obj.type === 'response.output_item.added' && obj.item) {
          const it = obj.item;
          if (it.type === 'function_call' || it.type === 'custom_tool_call' || it.type === 'web_search_call') {
            phase = 'working';
            sawToolCall = true;
            tool = String(it.name || (it.type === 'web_search_call' ? '联网搜索' : '工具调用'));
            pushNow(true);
          } else if (it.type === 'reasoning') {
            phase = 'thinking';
            pushNow(true);
          }
          return;
        }
        if (obj.type === 'response.function_call_arguments.delta' || obj.type === 'response.custom_tool_call_input.delta') {
          phase = 'working';
          sawToolCall = true;
          pushNow(false);
          return;
        }
        if (obj.type === 'response.output_text.delta') {
          phase = 'answering';
          if (typeof obj.delta === 'string' && obj.delta) {
            replyBuf += obj.delta;
            if (replyBuf.length > 1000) replyBuf = replyBuf.slice(-600);
          }
          pushNow(false);
          return;
        }
        if (obj.type === 'response.completed' || obj.type === 'response.incomplete') {
          sawTerminal = true;
          const outItems = obj.response && Array.isArray(obj.response.output) ? obj.response.output : [];
          const hasTool = sawToolCall || outItems.some((it) => it && (it.type === 'function_call' || it.type === 'custom_tool_call'));
          lastStopReason = hasTool ? 'tool_calls' : 'stop';
          phase = hasTool ? 'working' : 'done';
          pushNow(true);
          return;
        }
        if (obj.type === 'response.failed') {
          sawTerminal = true;
          phase = 'error';
          const msg = (obj.response && obj.response.error && obj.response.error.message)
            ? String(obj.response.error.message) : '模型响应失败';
          thinkingBuf = (thinkingBuf ? thinkingBuf + '\n' : '') + '⚠ ' + msg;
          pushNow(true);
          return;
        }
      }

      // 3) OpenAI / DeepSeek Chat Completions SSE
      if (Array.isArray(obj.choices) && obj.choices.length > 0) {
        const ch = obj.choices[0];
        const d = ch && ch.delta;
        if (d && typeof d === 'object') {
          const rTxt = typeof d.reasoning_content === 'string' ? d.reasoning_content
            : (typeof d.reasoning === 'string' ? d.reasoning
              : (typeof d.thinking === 'string' ? d.thinking : ''));
          if (rTxt) {
            phase = 'thinking';
            thinkingBuf += rTxt;
            if (thinkingBuf.length > 2400) thinkingBuf = thinkingBuf.slice(-1600);
            pushNow(false);
          }
          if (Array.isArray(d.tool_calls) && d.tool_calls.length > 0) {
            const tc = d.tool_calls[0];
            if (tc && tc.function && tc.function.name) {
              tool = String(tc.function.name);
            }
            sawToolCall = true;
            phase = 'working';
            pushNow(true);
          }
          if (typeof d.content === 'string' && d.content) {
            phase = 'answering';
            replyBuf += d.content;
            if (replyBuf.length > 1000) replyBuf = replyBuf.slice(-600);
            pushNow(false);
          }
        }
        if (ch && ch.finish_reason) {
          lastStopReason = String(ch.finish_reason);
          if (lastStopReason === 'tool_calls') {
            sawToolCall = true;
            phase = 'working';
            pushNow(true);
          }
        }
        return;
      }

      // 4) Google Gemini SSE (streamGenerateContent?alt=sse)
      if (Array.isArray(obj.candidates) && obj.candidates.length > 0) {
        const cand = obj.candidates[0];
        const parts = cand && cand.content && Array.isArray(cand.content.parts) ? cand.content.parts : [];
        for (const part of parts) {
          if (!part || typeof part !== 'object') continue;
          if (part.functionCall) {
            sawToolCall = true;
            phase = 'working';
            if (part.functionCall.name) tool = String(part.functionCall.name);
            pushNow(true);
          } else if (part.thought === true && typeof part.text === 'string' && part.text) {
            phase = 'thinking';
            thinkingBuf += part.text;
            if (thinkingBuf.length > 2400) thinkingBuf = thinkingBuf.slice(-1600);
            pushNow(false);
          } else if (typeof part.text === 'string' && part.text) {
            phase = 'answering';
            replyBuf += part.text;
            if (replyBuf.length > 1000) replyBuf = replyBuf.slice(-600);
            pushNow(false);
          }
        }
        if (cand && cand.finishReason) {
          const fr = String(cand.finishReason).toUpperCase();
          if (fr === 'SAFETY' || fr === 'RECITATION' || fr === 'MALFORMED_FUNCTION_CALL' || fr === 'BLOCKLIST') {
            sawTerminal = true;
            phase = 'error';
            thinkingBuf = (thinkingBuf ? thinkingBuf + '\n' : '') + '⚠ 模型中断：' + fr;
            pushNow(true);
          } else if (fr === 'STOP') {
            lastStopReason = sawToolCall ? 'tool_calls' : 'stop';
          }
        }
      }
    };

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (!value) continue;
        pending += decoder.decode(value, { stream: true });
        let nl;
        while ((nl = pending.indexOf('\n')) >= 0) {
          const line = pending.slice(0, nl).trim();
          pending = pending.slice(nl + 1);
          if (!line.startsWith('data:')) continue;
          const payload = line.slice(5).trim();
          if (!payload || payload === '[DONE]') {
            if (payload === '[DONE]') {
              sawTerminal = true;
              phase = (lastStopReason === 'tool_calls' || lastStopReason === 'tool_use' || sawToolCall) ? 'working' : 'done';
              if (activeStreamTurns.size <= 1 || phase === 'working') pushNow(true);
            }
            continue;
          }
          try {
            handleJson(JSON.parse(payload));
          } catch (_e) {}
        }
      }
    } catch (err) {
      if (isAbortLikeError(err)) {
        aborted = true;
      } else {
        streamErrMsg = (err && err.message) ? String(err.message) : '流读取中断';
      }
    } finally {
      activeStreamTurns.delete(turnId);
      try { reader.releaseLock(); } catch (_e) {}
      if (aborted) {
        if (activeStreamTurns.size === 0) {
          phase = 'idle';
          pushNow(true);
        }
      } else if (streamErrMsg && !sawTerminal) {
        if (activeStreamTurns.size === 0) {
          phase = 'error';
          thinkingBuf = (thinkingBuf ? thinkingBuf + '\n' : '') + '⚠ ' + streamErrMsg;
          pushNow(true);
        }
      } else if (!sawTerminal && phase !== 'done' && phase !== 'error') {
        phase = (lastStopReason === 'tool_use' || lastStopReason === 'tool_calls' || sawToolCall) ? 'working' : 'done';
        if (activeStreamTurns.size === 0 || phase === 'working') {
          pushNow(true);
        }
      }
    }
  }

  globalThis.fetch = async function wrappedFetch(input, init) {
    const nextInput = rewriteFetchUrl(input);
    const urlStr = extractUrlString(nextInput);
    const method = extractMethod(nextInput, init);
    const maybeLlm = looksLikeLlmStreamReq(urlStr, method, init);
    const turnId = maybeLlm ? ('t' + (++turnSeq) + '-' + Date.now()) : '';
    const startedAt = Date.now();

    if (maybeLlm) {
      activeStreamTurns.add(turnId);
      postThinkingToBridge({
        turnId,
        phase: 'thinking',
        tool: '',
        thinking: '正在等待模型开始思考…',
        reply: '',
      });
    }

    let res;
    try {
      res = await origFetch(nextInput, init);
    } catch (err) {
      if (maybeLlm) {
        activeStreamTurns.delete(turnId);
        if (activeStreamTurns.size === 0) {
          if (isAbortLikeError(err)) {
            postThinkingToBridge({ turnId, phase: 'idle', tool: '', thinking: '', reply: '' });
          } else {
            const msg = (err && err.message) ? String(err.message) : '网络请求失败';
            postThinkingToBridge({ turnId, phase: 'error', tool: '', thinking: '⚠ ' + msg, reply: '' });
          }
        }
      }
      throw err;
    }

    try {
      const ct = String((res && res.headers && res.headers.get('content-type')) || '').toLowerCase();
      if (maybeLlm) {
        if (res && res.ok && res.body && typeof res.body.tee === 'function' && ct.includes('text/event-stream')) {
          const [forCaller, forTap] = res.body.tee();
          consumeSseTap(forTap, turnId).catch(() => {});
          return new Response(forCaller, {
            status: res.status,
            statusText: res.statusText,
            headers: res.headers,
          });
        }
        // 非 SSE 响应或 HTTP 异常：立即收敛状态，绝不让球/岛在「思考中」卡死 90 秒
        activeStreamTurns.delete(turnId);
        if (activeStreamTurns.size === 0) {
          if (!res || !res.ok) {
            const code = res ? res.status : 0;
            postThinkingToBridge({
              turnId,
              phase: 'error',
              tool: '',
              thinking: code > 0 ? ('⚠ 模型请求失败（HTTP ' + code + '）') : '⚠ 模型请求失败',
              reply: '',
            });
          } else {
            const quick = (Date.now() - startedAt) < 400;
            postThinkingToBridge({
              turnId,
              phase: quick ? 'idle' : 'done',
              tool: '',
              thinking: '',
              reply: '',
            });
          }
        }
      }
    } catch (_e) {
      if (maybeLlm) activeStreamTurns.delete(turnId);
    }
    return res;
  };
})();

try {
  mod.syncBuiltinESMExports();
} catch (_e) {}

// 仅主进程按需加载一次，子进程不继承开关。自定义脚本与随包脚本分离。
if (process.env.TDSH_USER_PRELOAD === '1') {
  delete process.env.TDSH_USER_PRELOAD;
  const userFile = path.join(IS_BARE ? ROOTFS : '/', 'root/.dsh/preload.user.cjs');
  try {
    if (fs.existsSync(userFile) && fs.realpathSync(userFile) === userFile && fs.statSync(userFile).isFile()) {
      require(userFile);
    }
  } catch (_e) {
    console.warn('[Tdsh] 未能加载 ~/.dsh/preload.user.cjs，已跳过');
  }
}
