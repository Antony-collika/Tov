(function() {
${prefix}  function __stringify(v) {
    if (typeof v === 'string') return v;
    try { var j = JSON.stringify(v); return j === undefined ? String(v) : j; }
    catch (e) { return String(v); }
  }
  var __result = eval(${codeJson});
  if (__result !== null && (typeof __result === 'object' || typeof __result === 'function') && typeof __result.then === 'function') {
    return __result.then(__stringify, function(e) { throw e; });
  }
  return __stringify(__result);
})()