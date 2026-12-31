// Accept only one plain two-button dialog. Never choose a school-specific option.
((pattern) => {
  const visible = el => el.getClientRects().length && getComputedStyle(el).visibility !== 'hidden';
  const boxes = [...document.querySelectorAll('dialog[open],[role=dialog],.layui-layer-dialog,.messager-window,.ui-dialog,.modal.show')].filter(visible);
  if (!boxes.length) return 'none';
  const box = boxes[0];
  if (boxes.length !== 1 || window.__classscheConfirmed || !window.__classscheActed ||
      box.querySelector('iframe,select,textarea,input:not([type=button]),[contenteditable]')) return 'unknown';
  const buttons = [...box.querySelectorAll('button,[role=button],input[type=button],a')].filter(visible);
  const text = el => (el.value || el.innerText || '').replace(/\s/g, '');
  const yes = buttons.filter(b => /^(确定|确认|是)$/.test(text(b)));
  const no = buttons.filter(b => /^(取消|否)$/.test(text(b)));
  if (buttons.length !== 2 || yes.length !== 1 || no.length !== 1 || yes[0].matches(':disabled,[aria-disabled=true]')) return 'unknown';
  const message = text(box).replace(/^(提示|确认操作|操作提示|信息)/, '').replace(/(确定|确认|是|取消|否){2}$/, '');
  if (!new RegExp(pattern).test(message)) return 'unknown';
  window.__classscheConfirmed = true;
  yes[0].click();
  return 'confirmed';
})
