/**
 * android-bridge.js — Minha Saúde 360° (Android)
 *
 * Referência para o lado web: o aplicativo Android expõe um bridge nativo
 * em `window.AndroidBridge` (ver MainActivity.kt). Este arquivo NÃO é
 * carregado automaticamente; ele documenta a interface disponível para
 * o app web usar quando rodar dentro do wrapper Android.
 *
 * Métodos disponíveis:
 *   AndroidBridge.getAppVersion()  -> string, ex.: "1.0.0"
 *   AndroidBridge.isOnline()      -> boolean
 *   AndroidBridge.retry()         -> recarrega o app (usado na tela offline)
 *   AndroidBridge.shareText(txt)  -> abre o compartilhamento nativo
 *   AndroidBridge.showToast(msg)  -> exibe um Toast nativo
 */
(function () {
  window.MinhaSaude360Native = {
    isNative: function () {
      return typeof window.AndroidBridge !== "undefined";
    },
    getAppVersion: function () {
      return window.AndroidBridge ? window.AndroidBridge.getAppVersion() : "web";
    },
    isOnline: function () {
      return window.AndroidBridge ? window.AndroidBridge.isOnline() : navigator.onLine;
    },
    shareText: function (text) {
      if (window.AndroidBridge) window.AndroidBridge.shareText(text);
    },
    showToast: function (message) {
      if (window.AndroidBridge) window.AndroidBridge.showToast(message);
    },
  };
})();
