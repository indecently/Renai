const eventsBuffer = [];
let hudState = false;

function showJson(id, data) {
  const el = document.getElementById(id);
  if (el) el.textContent = typeof data === 'string' ? data : JSON.stringify(data, null, 2);
}

async function rpc(method, params = {}) {
  const resp = await fetch('/api/rpc', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ method, params })
  });
  const data = await resp.json();
  if (!data.ok) throw new Error(data.error || 'RPC failed');
  return data.result;
}

async function callSimple(method, params = {}) {
  try {
    return await rpc(method, params);
  } catch (e) {
    alert(`${method} failed: ${e.message}`);
    throw e;
  }
}

document.querySelectorAll('.nav-item').forEach(btn => {
  btn.addEventListener('click', () => {
    document.querySelectorAll('.nav-item').forEach(b => b.classList.remove('active'));
    document.querySelectorAll('.panel').forEach(p => p.classList.remove('active'));
    btn.classList.add('active');
    const tab = btn.getAttribute('data-tab');
    document.getElementById(`tab-${tab}`).classList.add('active');
  });
});

async function refreshConnection() {
  const res = await fetch('/api/connection');
  const info = await res.json();
  const statusEl = document.getElementById('connStatus');
  if (info.connected) {
    statusEl.textContent = `CONNECTED (${info.transportMode})`;
    statusEl.className = 'status-pill online';
  } else {
    statusEl.textContent = 'DISCONNECTED';
    statusEl.className = 'status-pill offline';
  }
  document.getElementById('portInput').value = info.port || 19876;
  document.getElementById('transportSelect').value = info.transportMode || 'HTTP_WS';
  const sel = document.getElementById('deviceSelect');
  sel.innerHTML = '';
  (info.devices || []).forEach(d => {
    const opt = document.createElement('option');
    opt.value = d.serial;
    opt.textContent = `${d.serial} (${d.state})`;
    sel.appendChild(opt);
  });
  if ((info.devices || []).length === 0) {
    const opt = document.createElement('option');
    opt.value = '';
    opt.textContent = 'No ADB devices';
    sel.appendChild(opt);
  }
}

document.getElementById('btnForward').addEventListener('click', async () => {
  const serial = document.getElementById('deviceSelect').value;
  const port = parseInt(document.getElementById('portInput').value || '19876', 10);
  const resp = await fetch('/api/adb/forward', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ serial, port })
  });
  const data = await resp.json();
  if (!data.ok) {
    alert(`ADB forward error: ${data.error}`);
  }
  await refreshConnection();
  if (data.ok) await refreshOverview();
});

document.getElementById('btnSaveConn').addEventListener('click', async () => {
  const port = parseInt(document.getElementById('portInput').value || '19876', 10);
  const token = document.getElementById('tokenInput').value;
  const transportMode = document.getElementById('transportSelect').value;
  await fetch('/api/connection', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ port, token, transportMode })
  });
  await refreshConnection();
});

document.getElementById('btnHud').addEventListener('click', async () => {
  hudState = !hudState;
  await callSimple('bridge.hud', { visible: hudState });
});

async function refreshOverview() {
  const [sys, chat, evts] = await Promise.all([
    rpc('system.info').catch(e => ({ error: e.message })),
    rpc('chat.state').catch(e => ({ error: e.message })),
    rpc('events.recent', { limit: 150 }).catch(() => ({ events: [] }))
  ]);
  showJson('systemInfoBox', sys);
  showJson('chatStateBox', chat);
  eventsBuffer.length = 0;
  (evts.events || []).forEach(e => eventsBuffer.push(e));
  renderEvents();
}

async function captureScreen() {
  const res = await callSimple('ui.screenshot');
  const box = document.getElementById('screenshotWrap');
  if (res.pngBase64) {
    box.innerHTML = `<img src="data:image/png;base64,${res.pngBase64}" alt="UI screenshot" />`;
  } else {
    box.textContent = 'Screenshot unavailable';
  }
}

async function navigateTo() {
  const route = document.getElementById('navRouteInput').value.trim();
  if (!route) return;
  await callSimple('nav.goto', { route });
  await refreshOverview();
}

function renderEvents() {
  const filter = (document.getElementById('eventFilter').value || '').toLowerCase();
  const list = document.getElementById('eventList');
  const visible = eventsBuffer.filter(e =>
    !filter ||
    (e.subsystem || '').toLowerCase().includes(filter) ||
    (e.name || '').toLowerCase().includes(filter) ||
    (e.message || '').toLowerCase().includes(filter)
  );
  document.getElementById('eventCount').textContent = `(${visible.length}/${eventsBuffer.length})`;
  list.innerHTML = visible.slice(-250).reverse().map(e => {
    const t = new Date(e.timestampMs || Date.now()).toLocaleTimeString();
    return `<div class="event-row ${e.level || 'INFO'}">[${t}] [${e.subsystem}:${e.name}] ${escapeHtml(e.message || '')}</div>`;
  }).join('');
}

function clearEventView() {
  eventsBuffer.length = 0;
  renderEvents();
}
document.getElementById('eventFilter').addEventListener('input', renderEvents);

async function loadPromptWaterfall() {
  const wf = await callSimple('prompt.waterfall');
  showJson('waterfallPreview', wf);
  const bars = document.getElementById('waterfallBars');
  if (!wf || !wf.maxTokens) {
    bars.innerHTML = '<div class="muted">No prompt recorded yet.</div>';
    return;
  }
  const limit = wf.inputContextLimitTokens || wf.maxTokens;
  const rows = [
    ['System', wf.staticSystemTokens],
    ['Digest', wf.digestTokens],
    ['Seeded History', wf.seededHistoryTokens],
    ['LTM Facts', wf.ltmTokens],
    ['Episodic', wf.episodicTokens],
    ['Workspace', wf.workspaceTokens],
    ['Document', wf.attachedDocTokens],
    ['User Turn', wf.userTurnTokens]
  ];
  bars.innerHTML = rows.map(([label, val]) => {
    const pct = Math.min(100, Math.round(((val || 0) / limit) * 100));
    return `<div class="bar-row"><span class="bar-label">${label} (${val || 0})</span><div class="bar-track"><div class="bar-fill" style="width:${pct}%"></div></div></div>`;
  }).join('');
}

async function runStatelessPrompt() {
  const prompt = document.getElementById('statelessPrompt').value;
  const temperature = parseFloat(document.getElementById('statelessTemp').value || '0.2');
  const maxOutputTokens = parseInt(document.getElementById('statelessMaxTok').value || '256', 10);
  const res = await callSimple('engine.run_stateless', { prompt, temperature, maxOutputTokens });
  showJson('statelessOut', res);
}

async function refreshSessions() {
  const res = await callSimple('chat.list_sessions');
  const sel = document.getElementById('sessionSelect');
  sel.innerHTML = '';
  (res.sessions || []).forEach(s => {
    const opt = document.createElement('option');
    opt.value = s.id;
    opt.textContent = `${s.title} (${s.isIncognito === 'true' ? 'Incognito' : 'Normal'})`;
    sel.appendChild(opt);
  });
}

async function createTestSession(incognito) {
  await callSimple('chat.create_session', { incognito, title: incognito ? 'DevTools Incognito' : 'DevTools Test' });
  await refreshSessions();
}

async function compactSelectedSession() {
  const sessionId = document.getElementById('sessionSelect').value;
  await callSimple('chat.compact', { sessionId });
}

async function sendChatMsg() {
  const text = document.getElementById('chatSendInput').value;
  await callSimple('chat.send', { text });
  const sid = document.getElementById('sessionSelect').value;
  const msgs = await callSimple('chat.messages', { sessionId: sid, limit: 20 });
  showJson('sessionMessagesOut', msgs);
}

async function explainLtm() {
  const sessionId = document.getElementById('ltmSessionId').value.trim();
  const query = document.getElementById('ltmQuery').value;
  const res = await callSimple('ltm.explain_rag', { sessionId, query });
  showJson('ltmOut', res);
}

async function loadLtmFacts() {
  const sessionId = document.getElementById('ltmSessionId').value.trim();
  const res = await callSimple('ltm.facts', { sessionId, includeInvalidated: true });
  showJson('ltmOut', res);
}

async function triggerLtmConsolidate() {
  const sessionId = document.getElementById('ltmSessionId').value.trim();
  const res = await callSimple('ltm.consolidate', { sessionId });
  showJson('ltmOut', res);
}

async function explainWorkspaceRag() {
  const query = document.getElementById('wsQuery').value;
  const res = await callSimple('rag.explain_workspace', { query });
  showJson('wsRagOut', res);
}

async function refreshWorkspace() {
  const [st, fl] = await Promise.all([
    rpc('workspace.state'),
    rpc('workspace.files')
  ]);
  showJson('workspaceStateBox', st);
  showJson('workspaceFilesBox', fl);
}

async function runAgentTask() {
  const prompt = document.getElementById('agentPromptInput').value;
  await callSimple('workspace.run_agent', { prompt });
  await refreshWorkspace();
}

async function acceptWorkspaceDiffs() {
  showJson('workspaceStateBox', await callSimple('workspace.accept_all_diffs'));
}

async function discardWorkspaceDiffs() {
  showJson('workspaceStateBox', await callSimple('workspace.discard_all_diffs'));
}

async function refreshVoice() {
  showJson('voiceStateBox', await callSimple('voice.state'));
}

async function pushAndInjectWav() {
  const localPath = document.getElementById('wavLocalPath').value.trim();
  const serial = document.getElementById('deviceSelect').value;
  const pushResp = await fetch('/api/adb/push-wav', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ localPath, serial })
  });
  const pushData = await pushResp.json();
  if (!pushData.ok) {
    showJson('wavOut', pushData);
    return;
  }
  const inj = await callSimple('voice.inject_wav', { wavPath: pushData.sandboxPath, mode: 'transcribe' });
  showJson('wavOut', inj);
}

async function testTts() {
  const text = document.getElementById('ttsTextInput').value;
  showJson('ttsOut', await callSimple('tts.test_speak', { text }));
}

async function refreshAssistant() { showJson('assistantOut', await callSimple('assistant.state')); }
async function testPrivacy() {
  const sampleUrl = document.getElementById('privUrl').value;
  showJson('assistantOut', await callSimple('assistant.test_privacy_redaction', { sampleUrl, sampleText: 'password=123' }));
}
async function refreshWeb() { showJson('webOut', await callSimple('web.state')); }
async function probeSsrf() {
  const url = document.getElementById('ssrfUrl').value;
  showJson('webOut', await callSimple('web.probe_policy', { url }));
}
async function refreshImageGen() { showJson('imgOut', await callSimple('image_gen.state')); }
async function triggerImageGen() {
  const prompt = document.getElementById('imgPrompt').value || 'test landscape';
  showJson('imgOut', await callSimple('image_gen.generate', { prompt }));
}

async function loadTables() { showJson('sqlOut', await callSimple('db.tables')); }
async function runSql() {
  const sql = document.getElementById('sqlInput').value;
  showJson('sqlOut', await callSimple('db.query_readonly', { sql }));
}
async function loadSettings() { showJson('settingsOut', await callSimple('settings.get_all')); }
async function loadLockStatus() { showJson('settingsOut', await callSimple('lock.status')); }
async function updateSetting() {
  const key = document.getElementById('setKey').value.trim();
  const value = document.getElementById('setVal').value;
  showJson('settingsOut', await callSimple('settings.set', { key, value }));
}

async function loadLocks() { showJson('locksOut', await callSimple('locks.status')); }
async function triggerTrim(level) { showJson('locksOut', await callSimple('lifecycle.trim_memory', { level })); }

async function applyFaults() {
  const graceRaw = document.getElementById('fltGrace').value.trim();
  const mockSearch = document.getElementById('fltMockSearch').value.trim();
  const scripted = document.getElementById('fltScriptedAgent').value.split('\n').map(s => s.trim()).filter(Boolean);
  const res = await callSimple('faults.set', {
    simulateFts5Unavailable: document.getElementById('fltFts5').checked,
    forceSemanticUnverified: document.getElementById('fltSemantic').checked,
    forceColdKvReset: document.getElementById('fltKvReset').checked,
    appLockGracePeriodOverrideMs: graceRaw ? parseInt(graceRaw, 10) : null,
    mockWebSearchJson: mockSearch || null,
    scriptedAgentResponses: scripted
  });
  showJson('faultsOut', res);
}

async function clearFaults() {
  showJson('faultsOut', await callSimple('faults.clear'));
}

async function runSuite() {
  const suite = document.getElementById('suiteSelect').value;
  document.getElementById('suiteOut').textContent = `Running '${suite}' suite...`;
  const resp = await fetch('/api/suite/run', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ suite })
  });
  showJson('suiteOut', await resp.json());
}

async function sendRawRpc() {
  const method = document.getElementById('rawMethod').value.trim();
  let params = {};
  try {
    params = JSON.parse(document.getElementById('rawParams').value || '{}');
  } catch (e) {
    alert(`Invalid JSON params: ${e.message}`);
    return;
  }
  showJson('rawOut', await callSimple(method, params));
}

function escapeHtml(s) {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

const evtSource = new EventSource('/api/events/stream');
evtSource.addEventListener('debug_event', ev => {
  try {
    const parsed = JSON.parse(ev.data);
    eventsBuffer.push(parsed);
    if (eventsBuffer.length > 500) eventsBuffer.shift();
    renderEvents();
  } catch (_) {}
});

refreshConnection().then(() => refreshOverview().catch(() => {}));
