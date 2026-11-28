// link-client.js —— 配对链路客户端 + ACP 客户端
//
// 纯 node:net / node:events，零第三方依赖。刻意与 DSH 解耦：
// 这个文件不 import 任何 @deepseek-ai/*，因此可以脱离 DSH 单独测试，
// 将来也能被电脑侧的同款插件直接复用。
//
// 链路两阶段：
//   1) 配对握手：一行 JSON {"type":"hello","proto":1,"code":...,"peer":{...}}
//                对端回 {"type":"pair_ok","peer":{...}} 或 pair_fail
//   2) ACP：此后按行分帧的 JSON-RPC 2.0（ACP v1），与本机 stdio 版完全一致
import net from 'node:net'

export class LinkError extends Error {
  constructor(message, code) { super(message); this.name = 'LinkError'; this.code = code }
}

const nowMs = () => Date.now()

export class LinkClient {
  /**
   * @param {object} opts
   * @param {string} opts.host 对端地址
   * @param {number} opts.port 对端端口
   * @param {string} opts.code 配对码
   * @param {string} [opts.peerName] 本端自称
   * @param {(msg:string)=>void} [opts.logger]
   * @param {boolean} [opts.autoApprove] 自动批准对端的权限请求（默认 true）
   */
  constructor(opts = {}) {
    this.host = opts.host
    this.port = opts.port
    this.code = opts.code
    this.peerName = opts.peerName || 'dsh-phone'
    this.autoApprove = opts.autoApprove !== false
    this.log = opts.logger || (() => {})

    this.sock = null
    this.buf = Buffer.alloc(0)
    this.phase = 'idle'          // idle | connecting | pairing | ready | closed
    this.peer = null
    this.lastError = null
    this.connectedAt = null

    this.nextId = 0
    this.pending = new Map()      // id -> {resolve, reject, timer}
    this.notifyHandlers = new Set()   // (method, params) => void
    this.permissionLog = []       // 最近若干次权限请求（供 UI 展示）
    this.closeReason = null
  }

  get status() {
    return {
      phase: this.phase,
      peer: this.peer,
      endpoint: this.host ? `${this.host}:${this.port}` : null,
      connectedAt: this.connectedAt,
      lastError: this.lastError,
      closeReason: this.closeReason,
      pendingCalls: this.pending.size,
      recentPermissions: this.permissionLog.slice(-5),
    }
  }

  /** 建立连接并完成配对握手。 */
  connect({ timeoutMs = 15000 } = {}) {
    if (this.phase === 'ready') return Promise.resolve(this.status)
    if (this.sock) this.close('重新连接')
    if (!this.host || !this.port) throw new LinkError('未配置对端地址', 'NO_TARGET')
    if (!this.code) throw new LinkError('未配置配对码', 'NO_CODE')

    return new Promise((resolve, reject) => {
      this.phase = 'connecting'
      this.closeReason = null
      this.lastError = null
      let settled = false
      let timer
      const settleOk = () => { if (settled) return; settled = true; clearTimeout(timer); resolve(this.status) }
      const settleErr = (err) => { if (settled) return; settled = true; clearTimeout(timer); reject(err) }

      const sock = net.connect({ host: this.host, port: this.port })
      this.sock = sock
      sock.setNoDelay(true)

      // ⚠️ 这个 'error' 监听器**永远不会被移除**。
      // socket 上的 'error' 若无人处理，Node 会抛未捕获异常并终止进程 ——
      // 在本插件里那等于"对端一断，宿主 harness 就崩"。
      const onError = (e) => {
        const err = e instanceof LinkError ? e : new LinkError(`对端连接出错：${e.code || e.message}`, e.code)
        if (this.phase !== 'ready') this.lastError = err.message
        this._failClosed(err)
        settleErr(err)
      }

      timer = setTimeout(() => {
        const err = new LinkError(`连接/配对超时（${timeoutMs}ms）`, 'TIMEOUT')
        this.lastError = err.message
        try { sock.destroy() } catch {}
        this._failClosed(err)
        settleErr(err)
      }, timeoutMs)

      sock.on('error', onError)
      sock.on('close', () => {
        const wasReady = this.phase === 'ready'
        this.closeReason = this.closeReason || '连接被对端关闭'
        this._failClosed(new LinkError('连接已关闭', 'CLOSED'))
        // 配对完成后的断开只让待处理调用失败；未配对的断开才算连接失败
        if (!wasReady) settleErr(new LinkError('连接在配对完成前被关闭', 'CLOSED_EARLY'))
      })
      sock.on('connect', () => {
        this.phase = 'pairing'
        this.log(`已连上 ${this.host}:${this.port}，发送配对握手`)
        try {
          sock.write(JSON.stringify({
            type: 'hello', proto: 1, code: this.code,
            peer: { name: this.peerName, platform: process.platform, node: process.version },
          }) + '\n')
        } catch (e) { onError(e) }
      })
      sock.on('data', (chunk) => { try { this._onData(chunk) } catch (e) { this.log(`处理入站数据出错（已忽略）：${e?.message ?? e}`) } })

      this._onPaired = () => {
        this.phase = 'ready'
        this.connectedAt = nowMs()
        settleOk()
      }
      this._onPairFailed = (reason) => {
        const err = new LinkError(`配对被拒绝：${reason}`, 'PAIR_REJECTED')
        this.lastError = err.message
        settleErr(err)
        this.close('配对被拒绝')
      }
    })
  }

  /** 链路失效：标记状态并让所有待处理调用失败。绝不抛异常。 */
  _failClosed(err) {
    this.phase = 'closed'
    this._rejectAll(err)
  }

  /** 统一的写入入口：把同步抛出转成可捕获的错误，避免在事件回调里炸掉进程。 */
  _write(obj) {
    if (!this.sock || this.phase === 'closed') throw new LinkError('链路已关闭', 'CLOSED')
    try { this.sock.write(JSON.stringify(obj) + '\n') }
    catch (e) {
      const err = new LinkError(`写入对端失败：${e.code || e.message}`, e.code)
      this.lastError = err.message
      this._failClosed(err)
      throw err
    }
  }

  close(reason = '主动断开') {
    this.closeReason = reason
    this.phase = 'closed'
    this._rejectAll(new LinkError(reason, 'CLOSED'))
    if (this.sock) { try { this.sock.destroy() } catch {} this.sock = null }
  }

  /** 发一条 ACP 请求并等响应。 */
  call(method, params, { timeoutMs = 600000 } = {}) {
    if (this.phase !== 'ready') throw new LinkError(`链路未就绪（当前 ${this.phase}）`, 'NOT_READY')
    const id = ++this.nextId
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id)
        reject(new LinkError(`${method} 超时（${Math.round(timeoutMs / 1000)}s）`, 'TIMEOUT'))
      }, timeoutMs)
      this.pending.set(id, { resolve, reject, timer })
      try { this._write({ jsonrpc: '2.0', id, method, params }) }
      catch (e) { this.pending.delete(id); clearTimeout(timer); reject(e) }
    })
  }

  onNotification(fn) { this.notifyHandlers.add(fn); return () => this.notifyHandlers.delete(fn) }

  // ── ACP 便捷方法 ────────────────────────────────────────────────

  async initialize() {
    const r = await this.call('initialize', { protocolVersion: 1, clientCapabilities: {} }, { timeoutMs: 60000 })
    this.agentInfo = r?.agentInfo
    this.agentCapabilities = r?.agentCapabilities
    return r
  }

  async listSessions({ timeoutMs = 30000 } = {}) {
    const r = await this.call('session/list', {}, { timeoutMs })
    return r?.sessions ?? []
  }

  async newSession(cwd) {
    const r = await this.call('session/new', { cwd, mcpServers: [] }, { timeoutMs: 60000 })
    return r?.sessionId
  }

  async resumeSession(sessionId, cwd) {
    await this.call('session/resume', { sessionId, cwd, mcpServers: [] }, { timeoutMs: 60000 })
    return sessionId
  }

  async closeSession(sessionId) {
    return this.call('session/close', { sessionId }, { timeoutMs: 30000 })
  }

  /**
   * 派一项任务给对端 agent，等它做完。
   * @param {string} sessionId
   * @param {string} text
   * @param {{timeoutMs?:number, onUpdate?:Function}} [opts]
   * @returns {Promise<{text:string, toolCalls:Array, stopReason:string, transcript:string}>}
   */
  async prompt(sessionId, text, { timeoutMs = 900000, onUpdate } = {}) {
    const state = { texts: [], toolCalls: [], order: [] }
    const off = this.onNotification((method, params) => {
      if (method !== 'session/update') return
      if (params?.sessionId !== sessionId) return
      this._absorbUpdate(state, params.update)
      if (onUpdate) { try { onUpdate(params.update, state) } catch {} }
    })
    try {
      const r = await this.call('session/prompt', {
        sessionId, prompt: [{ type: 'text', text }],
      }, { timeoutMs })
      return {
        text: state.texts.join(''),
        toolCalls: state.toolCalls,
        stopReason: r?.stopReason ?? 'unknown',
        transcript: this._renderTranscript(state),
      }
    } finally { off() }
  }

  // ── 内部 ────────────────────────────────────────────────────────

  _absorbUpdate(state, u) {
    if (!u || typeof u !== 'object') return
    switch (u.sessionUpdate) {
      case 'agent_message_chunk':
        if (u.content?.type === 'text') state.texts.push(u.content.text)
        break
      case 'tool_call': {
        const call = { id: u.toolCallId, title: u.title, kind: u.kind, status: u.status, input: u.rawInput }
        state.toolCalls.push(call)
        state.order.push({ type: 'tool', id: u.toolCallId })
        break
      }
      case 'tool_call_update': {
        const hit = state.toolCalls.find((c) => c.id === u.toolCallId)
        if (hit) { if (u.status) hit.status = u.status; if (u.title) hit.title = u.title }
        break
      }
      default: break
    }
  }

  _renderTranscript(state) {
    const lines = []
    for (const item of state.order) {
      if (item.type === 'tool') {
        const c = state.toolCalls.find((x) => x.id === item.id)
        if (c) lines.push(`$ ${c.title || c.kind || 'tool'}${c.status ? `  [${c.status}]` : ''}`)
      }
    }
    if (state.texts.length) lines.push('', state.texts.join('').trim())
    return lines.join('\n').trim()
  }

  _onData(chunk) {
    try { this._onDataInner(chunk) } catch (e) { this.log(`入站分发出错（已忽略）：${e?.message ?? e}`) }
  }

  _onDataInner(chunk) {
    this.buf = Buffer.concat([this.buf, chunk])
    let nl
    while ((nl = this.buf.indexOf(0x0a)) >= 0) {
      const line = this.buf.subarray(0, nl).toString('utf8')
      this.buf = this.buf.subarray(nl + 1)
      if (!line.trim()) continue
      let msg
      try { msg = JSON.parse(line) } catch { this.log(`坏帧（已忽略）：${line.slice(0, 160)}`); continue }
      this._dispatch(msg)
    }
  }

  _dispatch(msg) {
    // 配对阶段
    if (this.phase === 'pairing') {
      if (msg.type === 'pair_ok') {
        this.peer = msg.peer ?? null
        this.log(`配对成功：${JSON.stringify(this.peer)}`)
        try { this._onPaired?.() } catch {}
        return
      }
      if (msg.type === 'pair_fail') { try { this._onPairFailed?.(msg.reason || '未知原因') } catch {} return }
      // 对端可能直接开始说话（兼容旧版）：落到下面按 JSON-RPC 处理
    }
    // ACP 响应
    if (msg.id !== undefined && msg.method === undefined) {
      const p = this.pending.get(msg.id)
      if (!p) return
      this.pending.delete(msg.id); clearTimeout(p.timer)
      if (msg.error) p.reject(new LinkError(`对端返回错误：${msg.error.message ?? JSON.stringify(msg.error)}`, msg.error.code))
      else p.resolve(msg.result)
      return
    }
    // 对端 → 本端的请求（当前只有权限请求）
    if (msg.id !== undefined && msg.method === 'session/request_permission') {
      this._answerPermission(msg)
      return
    }
    // 通知
    if (msg.method) {
      for (const fn of this.notifyHandlers) { try { fn(msg.method, msg.params) } catch {} }
    }
  }

  _answerPermission(msg) {
    const options = msg.params?.options ?? []
    const allow = options.find((o) => /allow/i.test(o.kind ?? '') || /allow/i.test(o.optionId ?? '')) ?? options[0]
    const record = {
      at: new Date().toISOString(),
      title: msg.params?.toolCall?.title ?? msg.params?.toolCall?.kind ?? '(未命名)',
      decision: this.autoApprove ? 'approved' : 'denied',
      optionId: this.autoApprove ? allow?.optionId : undefined,
    }
    this.permissionLog.push(record)
    this.log(`对端请求权限：${record.title} → ${record.decision}`)
    const reply = (this.autoApprove && allow)
      ? { jsonrpc: '2.0', id: msg.id, result: { outcome: { outcome: 'selected', optionId: allow.optionId } } }
      : { jsonrpc: '2.0', id: msg.id, result: { outcome: { outcome: 'cancelled' } } }
    try { this._write(reply) } catch { /* 链路已断，忽略 */ }
  }

  _rejectAll(err) {
    for (const [, p] of this.pending) { clearTimeout(p.timer); p.reject(err) }
    this.pending.clear()
  }
}
