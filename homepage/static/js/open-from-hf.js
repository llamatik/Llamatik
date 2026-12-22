/* /open_from_hf landing page.
 *
 * Reads ?model=<owner/repo>[&file=<path>.gguf] from the address, checks it with the same rules as the app, and
 * shows it. Nothing is sent anywhere, nothing is stored, and nothing opens by itself: "Open in Llamatik" is a
 * plain link that the visitor has to click. Text is always set with textContent, never as HTML.
 */
(function () {
  'use strict';

  var REPO = /^[A-Za-z0-9][A-Za-z0-9._-]{0,95}\/[A-Za-z0-9][A-Za-z0-9._-]{0,95}$/;
  var SEGMENT = /^[A-Za-z0-9_][A-Za-z0-9._()+=,~@-]*$/;

  function validRepo(id) {
    return REPO.test(id) && id.indexOf('..') < 0 && id.indexOf('--') < 0;
  }

  function validFile(path) {
    if (!path || path.length > 256 || path.charAt(0) === '/' || path.charAt(path.length - 1) === '/' || path.indexOf('\\') >= 0) return false;
    if (!/\.gguf$/i.test(path)) return false;
    return path.split('/').every(function (s) { return s !== '.' && s !== '..' && SEGMENT.test(s) && s.indexOf('..') < 0; });
  }

  /** The request in the address, or null when it is missing or not in the expected form. */
  function read(search) {
    if (!search || search.length > 2048) return null;
    var params;
    try { params = new URLSearchParams(search); } catch (e) { return null; }
    var seen = {};
    var ok = true;
    params.forEach(function (value, key) {
      if ((key !== 'model' && key !== 'file') || seen[key]) ok = false;
      seen[key] = true;
    });
    if (!ok || !seen.model) return null;
    var model = (params.get('model') || '').trim();
    var file = (params.get('file') || '').trim();
    if (!validRepo(model)) return null;
    if (file && !validFile(file)) return null;
    return { model: model, file: file || null };
  }

  function query(request) {
    var q = 'model=' + encodeURIComponent(request.model);
    if (request.file) q += '&file=' + encodeURIComponent(request.file);
    return q;
  }

  function init() {
    var card = document.getElementById('ohfModel');
    var invalid = document.getElementById('ohfInvalid');
    if (!card || !invalid) return;
    var request = read(window.location.search);
    if (!request) {
      invalid.hidden = false;
      return;
    }

    document.getElementById('ohfRepo').textContent = request.model;
    document.getElementById('ohfFile').textContent =
      request.file || document.querySelector('.ohf').getAttribute('data-i18n-any-file') || '';

    // The app's own scheme. Android, iOS and the desktop apps register it; the visitor has to click it.
    document.getElementById('ohfOpen').setAttribute('href', 'llamatik://open_from_hf?' + query(request));

    // A link back to the model: only the repository, built from validated characters.
    document.getElementById('ohfHf').setAttribute('href',
      'https://huggingface.co/' + request.model.split('/').map(encodeURIComponent).join('/'));

    card.hidden = false;

    // Keep the model and file when moving to the download page or to another language of this page.
    var keep = '?' + query(request);
    Array.prototype.forEach.call(document.querySelectorAll('[data-keep-query], .lang-menu a'), function (a) {
      var url;
      try { url = new URL(a.getAttribute('href') || '', window.location.href); } catch (e) { return; }
      // Only addresses on this site, and only when they carry no query of their own.
      if (url.origin === window.location.origin && !url.search) {
        a.setAttribute('href', url.pathname + keep + url.hash);
      }
    });
  }

  // For the tests in homepage/tests, which run the same code under Node.
  if (typeof module !== 'undefined' && module.exports) module.exports = { read: read, query: query, validRepo: validRepo, validFile: validFile };

  if (typeof document !== 'undefined') {
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
  }
})();
