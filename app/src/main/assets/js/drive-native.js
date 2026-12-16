/* Ponte JS da cópia automática no Google Drive para a app Android.
 * O login Google e as chamadas à Drive API são feitos em Java
 * (GoogleDrive.java); o browser é aberto para o consentimento e o token
 * regressa por pt.horasextra://oauth.
 */
(function (root) {
  'use strict';

  var listeners = [];
  var pendingAuth = null;
  var pendingOps = {};
  var busyOps = 0;
  var opSeq = 0;

  function nativeApi() {
    return (root.AndroidHost && typeof root.AndroidHost.driveStatus === 'function')
      ? root.AndroidHost : null;
  }
  function configured() { return !!nativeApi(); }
  function parse(s) { try { return JSON.parse(s); } catch (e) { return null; } }
  function getStatus() {
    var a = nativeApi();
    if (!a) {
      return { configured: false, enabled: false, authorized: false, gisReady: true,
        busy: false, lastSync: 0, error: '' };
    }
    var st = null;
    try { st = parse(a.driveStatus()); } catch (e) { st = null; }
    if (!st) { st = {}; }
    st.configured = true;
    st.gisReady = true;
    st.busy = busyOps > 0;
    return st;
  }
  function emit() {
    var st = getStatus();
    for (var i = 0; i < listeners.length; i++) {
      try { listeners[i](st); } catch (e) { /* ignorar */ }
    }
  }
  function onStatus(fn) { if (typeof fn === 'function') { listeners.push(fn); } }
  function init() { emit(); }

  function connect() {
    var a = nativeApi();
    if (!a) { return Promise.reject(new Error('Google Drive não disponível.')); }
    if (pendingAuth) {
      // O utilizador voltou sem concluir e tocou outra vez: substitui o pedido.
      var old = pendingAuth;
      pendingAuth = null;
      clearTimeout(old.timer);
      old.reject(new Error('Login Google cancelado.'));
      emit();
    }
    var p = {};
    p.promise = new Promise(function (resolve, reject) {
      p.resolve = resolve;
      p.reject = reject;
    });
    p.timer = setTimeout(function () {
      if (pendingAuth === p) {
        pendingAuth = null;
        clearTimeout(p.timer);
        p.reject(new Error('Tempo esgotado no login Google. Tenta novamente.'));
        emit();
      }
    }, 300000);
    pendingAuth = p;
    try {
      a.driveStartAuth();
    } catch (e) {
      pendingAuth = null;
      clearTimeout(p.timer);
      p.reject(e);
      emit();
    }
    return p.promise;
  }

  root.__driveNativeAuth = function (ok, error) {
    var p = pendingAuth;
    pendingAuth = null;
    if (p) {
      clearTimeout(p.timer);
      if (ok) { p.resolve(true); }
      else { p.reject(new Error(error || 'Não foi possível ligar o Google Drive.')); }
    }
    emit();
  };

  function ensureToken(interactive) {
    var st = getStatus();
    if (st.authorized) { return Promise.resolve(true); }
    if (interactive) { return connect(); }
    var e = new Error('Sessão Google expirada. Toca em Reconectar Google Drive.');
    e.needsAuth = true;
    return Promise.reject(e);
  }

  function runOp(call) {
    return new Promise(function (resolve, reject) {
      var a = nativeApi();
      if (!a) { reject(new Error('Google Drive não disponível.')); return; }
      var id = 'op' + (++opSeq) + '-' + Date.now();
      pendingOps[id] = { resolve: resolve, reject: reject };
      busyOps++;
      emit();
      try { call(a, id); }
      catch (e) {
        delete pendingOps[id];
        busyOps = Math.max(0, busyOps - 1);
        reject(e);
        emit();
      }
    });
  }

  function uploadBackup(json) {
    if (!getStatus().enabled) {
      var e = new Error('Liga primeiro o Google Drive.');
      e.needsAuth = true;
      return Promise.reject(e);
    }
    return runOp(function (a, id) { a.driveUpload(id, json); });
  }

  function downloadBackup() {
    if (!getStatus().enabled) {
      var e = new Error('Liga primeiro o Google Drive.');
      e.needsAuth = true;
      return Promise.reject(e);
    }
    return runOp(function (a, id) { a.driveDownload(id); }).then(function (res) {
      if (!res || res.found === false) { return null; }
      return { text: res.text || '', modifiedTime: res.modifiedTime || '' };
    });
  }

  root.__driveNativeOp = function (id, resultJson) {
    var op = pendingOps[id];
    if (!op) { return; }
    delete pendingOps[id];
    busyOps = Math.max(0, busyOps - 1);
    var res = parse(resultJson) || { ok: false, error: 'Resposta inválida do Google Drive.' };
    if (res.ok) {
      op.resolve(res);
    } else {
      var e = new Error(res.error || 'Falha no Google Drive.');
      if (res.needsAuth) { e.needsAuth = true; }
      op.reject(e);
    }
    emit();
  };

  root.__driveNativeStatusChanged = function () { emit(); };

  function disconnect() {
    var a = nativeApi();
    if (a && typeof a.driveDisconnect === 'function') {
      try { a.driveDisconnect(); } catch (e) { /* ignorar */ }
    }
    emit();
  }

  function gisReady() { return true; }
  function friendly(err) { return (err && err.message) ? err.message : String(err); }

  root.HorasDrive = {
    init: init,
    configured: configured,
    connect: connect,
    disconnect: disconnect,
    ensureToken: ensureToken,
    uploadBackup: uploadBackup,
    downloadBackup: downloadBackup,
    getStatus: getStatus,
    onStatus: onStatus,
    gisReady: gisReady,
    friendly: friendly
  };
})(typeof self !== 'undefined' ? self : this);
