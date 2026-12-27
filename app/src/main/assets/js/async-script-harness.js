
(function () {
  function stringify(v) {
    if (v === undefined || v === null) return "null";
    if (typeof v === "object") {
      try { return JSON.stringify(v); } catch (e) { return String(v); }
    }
    return String(v);
  }
  function messageOf(e) {
    return (e && e.message) ? String(e.message) : String(e);
  }
  if (window.__tovRecordedContinueFor !== ${runId}) {
    window.__tovRecordedStartAt = 0;
  }
  window.__tovRecordedContinueFor = null;
  window.__tovRecordedProgress = null;
  var slot = { id: ${runId}, state: "running", value: "", error: "" };
  window.__tovScriptRun = slot;
  try {
    var result = (${code});
    if (result && typeof result.then === "function") {
      result.then(function (v) {
        slot.state = "done"; slot.value = stringify(v);
      }, function (e) {
        slot.state = "error"; slot.error = messageOf(e);
      });
    } else {
      slot.state = "done"; slot.value = stringify(result);
    }
  } catch (e) {
    slot.state = "error"; slot.error = messageOf(e);
  }
  return "started";
})()
