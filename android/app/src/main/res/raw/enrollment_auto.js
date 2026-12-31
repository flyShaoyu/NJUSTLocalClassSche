// Same detail page as a manual operation. Check both lists before activating one button.
((act, request) => {
  const {id, code, drop, targetId, targetCode, selected} = request;
  if ([...document.querySelectorAll('dialog[open],[role=dialog],.layui-layer-dialog,.messager-window,.ui-dialog,.modal.show')]
      .some(el => el.getClientRects().length && getComputedStyle(el).visibility !== 'hidden')) return 'unknown';
  if (!Array.isArray(window.xkkcData) || !Array.isArray(window.yxkcData)) return 'unknown';
  const current = window.yxkcData.filter(Boolean).map(row => [String(row[0] ?? ''), String(row[22])]);
  const keys = list => JSON.stringify(list.map(row => JSON.stringify(row)).sort());
  if (keys(selected) !== keys(current)) return 'changed';
  const seats = window.xkkcData.filter(row => row && String(row[11]) === targetId && String(row[12]) === targetCode);
  if (seats.length !== 1 || !/^\d+$/.test(String(seats[0][5])) || Number(seats[0][5]) < 1) return 'full';
  if (act(targetId, targetCode, false, false) !== 'ready') return 'unavailable';
  if (drop && (id === targetId || !['ready','dropOnly'].includes(act(id, code, true, false)))) return 'mismatch';
  if (!drop && (id !== targetId || code !== targetCode)) return 'mismatch';
  return act(id, code, drop, true, request.confirmationPattern);
})
