// Executed only on the school's own detail page, without a JavascriptInterface.
// The check never activates a control. Only the authorized activation phase clicks.
((section, code, drop, activate, confirmationPattern) => {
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
  // The official page uses absolute HTTP URLs in $.post even on its HTTPS detail page.
  // Preserve its request data and callbacks. Never initiate a request here.
  const jq = window.$;
  if (location.origin === 'https://bkjw.njust.edu.cn' && typeof jq?.post === 'function') {
    const original = jq.post;
    const path = '/njlgdx/xk/' + (drop ? 'processTx' : 'processXk');
    window.__classscheResult = 'idle';
    jq.post = function(url, data, callback, ...rest) {
      const parsed = typeof url === 'string' ? new URL(url, location.href) : null;
      if (!parsed || !['http://bkjw.njust.edu.cn','https://bkjw.njust.edu.cn'].includes(parsed.origin) ||
          parsed.pathname !== path || parsed.username || parsed.password) {
        return original.apply(this, arguments);
      }
      window.__classscheResult = 'pending';
      const receive = function(json) {
        const flag = drop ? json?.txFlag : json?.xkFlag;
        window.__classscheResult = [2,3].includes(Number(json?.flag1)) || json?.cacheFlag ? 'session' :
          [true,1,'1','true'].includes(flag) ? 'accepted' : 'rejected';
        return callback?.apply(this, arguments);
      };
      try {
        const request = original.call(this, location.origin + path + parsed.search, data, receive, ...rest);
        request?.fail?.((xhr, reason) => {
          window.__classscheResult = reason === 'parsererror' ? 'invalid' :
            reason === 'timeout' ? 'timeout' : 'http-' + Number(xhr.status || 0);
        });
        return request;
      } catch (error) {
        window.__classscheResult = 'error';
        throw error;
      }
    };
  }
  // Leave the official prompt and its options intact, block other row actions.
  document.addEventListener('click', event => {
    const other = event.target.closest('#tbKxkc [onclick],#tbYxkc [onclick]');
    if (other && (other !== target || event.isTrusted)) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, true);
  target.scrollIntoView({block:'center'});
  // The school's inline handler calls confirm synchronously. Limit this decision to
  // that one click on the validated detail page, never a child frame or later prompt.
  if (!confirmationPattern) { target.click(); return 'opened'; }
  if (window !== top || location.origin !== 'https://bkjw.njust.edu.cn' ||
      location.pathname !== '/njlgdx/xk/getXkInfo') return 'redirect';
  const prompt = new RegExp(confirmationPattern);
  const original = window.confirm;
  let accepted = false, refused = false;
  window.confirm = message => {
    if (accepted || refused || !prompt.test(String(message).replace(/\s/g,''))) {
      refused = true;
      return false;
    }
    accepted = true;
    return true;
  };
  try {
    target.click();
    if (refused) return 'unknown';
    return accepted ? 'confirmed' : 'opened';
  } finally {
    window.confirm = original;
  }
})
