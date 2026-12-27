(async function (args) {
var motion = function (name, params) { return new Promise(function (resolve, reject) {window.__tovMotionQueue = window.__tovMotionQueue || [];window.__tovMotionQueue.push({name: String(name), params: params || {}, resolve: resolve, reject: reject});}); };
${code}
})(${values})