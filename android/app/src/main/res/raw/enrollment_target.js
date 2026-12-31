// Executed only on the school's own detail page, without a JavascriptInterface.
// The check never activates a control. A second, explicit native tap is required.
((section, code, drop, activate) => {
  const buttons = (selector, handler) => [...document.querySelectorAll(selector + ' [onclick]')].filter(node => {
    const call = node.getAttribute('onclick') || '';
    const args = call.match(/^\s*(?:return\s+)?(\w+)\s*\(\s*this\s*,\s*(['"])([\w-]+)\2\s*[,)]/);
    return args && args[1] === handler && args[3] === section;
  });
  const enabled = el => !el.matches(':disabled,[aria-disabled="true"]') &&
    getComputedStyle(el).visibility !== 'hidden' && el.getClientRects().length > 0;
  const left = buttons('#tbKxkc', 'funXk');
  const canPick = left.length === 1 && enabled(left[0]) && left[0].closest('tr')?.textContent.includes(code);
  if (!drop && !canPick) {
    return '可选列表中找不到可操作的同一教学班，已停止';
  }
  const right = buttons('#tbYxkc', 'funTx');
  const target = drop ? right[0] : left[0];
  if (drop && (right.length !== 1 || !enabled(target) || !target.closest('tr')?.textContent.includes(code))) {
    return '校方未提供对应教学班的退选按钮';
  }
  if (!drop && right.length) return '这个教学班已经选过了';
  if (!activate) return drop && !canPick ? 'dropOnly' : 'ready';
  if (window.__classscheActed) return '本次操作已经发起，请核对结果';
  window.__classscheActed = true;
  // Leave the official prompt and its options intact, block other row actions.
  document.addEventListener('click', event => {
    const other = event.target.closest('#tbKxkc [onclick],#tbYxkc [onclick]');
    if (other && (other !== target || event.isTrusted)) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, true);
  target.scrollIntoView({block:'center'});
  target.click();
  return 'opened';
})
