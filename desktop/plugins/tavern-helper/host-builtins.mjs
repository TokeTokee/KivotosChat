export function installBuiltins(api, context) {
  // Local estimates for prompt inspection only. The provider returns billed usage separately.
  function tokenEstimate(text) {
    let ascii = 0, other = 0;
    for (const ch of String(text)) { if (ch.codePointAt(0) < 128) ascii++; else other++; }
    return Math.ceil(ascii / 4) + other;
  }

  // Match TavernHelper's vision estimate including the two intermediate rounding steps.
  async function getImageTokenCost(url, quality) {
    if (quality === 'low') return 85;
    if (!/^data:image\//i.test(url)) throw Error('需要图片 data URL');
    const size = await new Promise((resolve, reject) => {
      const image = new Image();
      image.onload = () => resolve([image.naturalWidth, image.naturalHeight]);
      image.onerror = () => reject(Error('无法解码图片'));
      image.src = url;
    });
    const [width, height] = size;
    if (!(width > 0 && height > 0)) throw Error('图片缺少尺寸');
    if (quality === 'auto' && width <= 512 && height <= 512) return 85;
    const scale = 2048 / Math.min(width, height);
    const w = Math.round(width * scale), h = Math.round(height * scale);
    const final = 768 / Math.min(w, h);
    return 85 + 170 * Math.ceil(Math.round(w * final) / 512) * Math.ceil(Math.round(h * final) / 512);
  }

  async function copyText(value) {
    const text = String(value);
    try { await navigator.clipboard.writeText(text); return; } catch {}
    const input = document.createElement('textarea'), previous = document.activeElement;
    input.value = text;
    document.body.append(input);
    try {
      input.select();
      if (!document.execCommand('copy')) throw Error('当前窗口无法写入剪贴板');
    } finally { input.remove(); previous?.focus?.(); }
  }

  const currentChat = () => api.getCurrentChatId();
  const visibleFloors = () => Array.from(document.querySelectorAll('#chat > .mes[mesid]'));
  async function reloadChatWithoutEvents() {
    const id = currentChat();
    if (!id) return false;
    await context.saveChatConditional();
    if (id !== currentChat()) return false;
    for (const floor of visibleFloors()) {
      if (id !== currentChat()) return false;
      const index = Number(floor.getAttribute('mesid'));
      const node = floor.querySelector('.mes_text'), row = context.chat[index];
      // Native floors already reflect the database. Only dirty/HTML floors need a bridge round-trip.
      if (row && node && (node.childElementCount || node.textContent !== row.mes)) await api.refreshOneMessage(index);
    }
    return id === currentChat();
  }

  async function reloadAndRenderChatWithoutEvents() {
    const id = currentChat();
    if (!await reloadChatWithoutEvents()) return;
    for (const floor of visibleFloors()) {
      if (id !== currentChat()) return;
      const index = Number(floor.getAttribute('mesid')), user = floor.getAttribute('is_user') === 'true';
      await api.eventEmit(user ? 'user_message_rendered' : 'character_message_rendered', index, ...(user ? [] : ['normal']));
    }
  }

  // The native app's settings live outside the script document. Build inspectable projections on demand.
  let mirror;
  function panelNode(tag, id) {
    const existing = document.getElementById(id);
    if (existing) return existing;
    if (!mirror) {
      mirror = document.createElement('section');
      mirror.hidden = true;
      document.body.append(mirror);
    }
    const node = document.createElement(tag);
    node.id = id;
    mirror.append(node);
    return node;
  }

  let editorSequence = 0;
  async function reloadEditor(file, loadIfNotSelected = false) {
    const names = api.getWorldbookNames(), index = names.indexOf(file);
    if (index < 0) return;
    const select = panelNode('select', 'world_editor_select');
    const previousName = select.selectedOptions?.[0]?.textContent;
    if (select.parentNode === mirror) {
      select.replaceChildren(...names.map((name, i) => {
        const option = document.createElement('option');
        option.value = String(i); option.textContent = name; return option;
      }));
      if (names.includes(previousName)) select.value = String(names.indexOf(previousName));
    }
    if (!loadIfNotSelected && Number(select.value) !== index) return;
    const sequence = ++editorSequence;
    select.value = String(index);
    select.dispatchEvent(new Event('change', {bubbles: true}));
    if (select.parentNode !== mirror) return;
    const entries = await api.getWorldbook(file);
    if (sequence !== editorSequence || select.value !== String(index)) return;
    const list = panelNode('div', 'world_popup_entries_list');
    list.replaceChildren(...entries.map(entry => {
      const row = document.createElement('div');
      row.className = 'world_entry';
      row.setAttribute('uid', String(entry.uid)); row.dataset.uid = String(entry.uid);
      row.textContent = entry.name || entry.content || ''; return row;
    }));
  }

  function debounce(fn) {
    let timer;
    return (...args) => {
      clearTimeout(timer);
      timer = setTimeout(() => {
        Promise.resolve().then(() => fn(...args)).catch(error => {
          const status = document.querySelector('output');
          if (status) status.textContent = String(error);
        });
      }, 1000);
    };
  }

  const lastRequest = Symbol.for('kivotos.last-script-prompts');
  const promptManager = {
    get messages() {
      const rows = api[lastRequest] ?? [];
      return rows.length ? [{identifier: 'chat', collection: rows.map((row, i) =>
        ({...row, identifier: String(i), tokens: tokenEstimate(row.content)}))}] : [];
    },
    getPromptCollection() {
      const prompts = api.getPreset('in_use').prompts;
      return {collection: prompts.map(p => ({...p, identifier: p.id, content: p.content ?? '',
        injection_position: Number(p.position?.type === 'in_chat'), injection_depth: p.position?.depth ?? 0,
        injection_order: p.position?.order ?? 0, marker: api.isPresetPlaceholderPrompt(p), system_prompt: api.isPresetSystemPrompt(p)}))};
    }
  };

  function renderPromptManager(afterTryGenerate = false) {
    const list = panelNode('ul', 'completion_prompt_manager_list');
    const {collection} = promptManager.getPromptCollection();
    list.replaceChildren(...collection.map(p => {
      const row = document.createElement('li');
      row.className = 'completion_prompt_manager_prompt';
      row.dataset.pmIdentifier = p.identifier;
      row.setAttribute('aria-disabled', String(p.enabled === false));
      row.textContent = p.name || p.identifier;
      return row;
    }));
    if (afterTryGenerate) list.dataset.estimatedTokens = String(promptManager.messages
      .flatMap(group => group.collection).reduce((total, message) => total + message.tokens, 0));
    else delete list.dataset.estimatedTokens;
  }

  promptManager.render = renderPromptManager;
  promptManager.renderDebounced = debounce(renderPromptManager);
  const builtin = {
    addOneMessage: (row, options) => api[Symbol.for('kivotos.render-one')](row, options),
    renderMarkdown: text => new globalThis.showdown.Converter().makeHtml(String(text)),
    uuidv4: context.uuidv4,
    saveSettings: context.saveSettingsDebounced,
    copyText, getImageTokenCost,
    // The public TavernHelper protocol uses a constant estimate independent of duration/codec.
    getVideoTokenCost: async () => 1000,
    duringGenerating: () => api[Symbol.for('kivotos.generating')](),
    parseRegexFromString(value) {
      const match = /^\/(.+?)\/([gimsuy]*)$/s.exec(String(value));
      if (!match || /(^|[^\\])\//.test(match[1])) return null;
      try { return new RegExp(match[1], match[2]); } catch { return null; }
    },
    reloadChatWithoutEvents, reloadAndRenderChatWithoutEvents, reloadEditor, reloadEditorDebounced: debounce(reloadEditor),
    renderPromptManager, renderPromptManagerDebounced: promptManager.renderDebounced, promptManager
  };
  api.builtin = builtin;
  context.addOneMessage = builtin.addOneMessage;
  context.getTokenCountAsync = async text => tokenEstimate(text);
}

