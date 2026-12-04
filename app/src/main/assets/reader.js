/*
 * Home Library EPUB pager. Injected into every chapter by EpubReader.kt.
 * Lays the chapter out in screen-sized CSS columns, then "turns pages" by scrolling
 * one screen width at a time. Talks back to Kotlin through window.Android.
 */
(function () {
  if (window.HL && window.HL.installed) return;
  var HL = { installed: true, page: 0, count: 1, W: 0, H: 0 };

  function scroller() { return document.scrollingElement || document.documentElement; }

  HL.applyStyle = function (s) {
    var st = document.getElementById('hl-style');
    if (!st) {
      st = document.createElement('style');
      st.id = 'hl-style';
      (document.head || document.documentElement).appendChild(st);
    }
    var W = window.innerWidth, H = window.innerHeight;
    HL.W = W; HL.H = H;
    var mh = s.mh, mt = s.mt, mb = s.mb;
    var colW = W - 2 * mh;
    var colH = H - mt - mb;
    var font = s.plain ? 'font-family:sans-serif !important;' : '';
    st.textContent =
      'html{height:' + H + 'px !important;width:' + W + 'px !important;overflow:hidden !important;' +
        'margin:0 !important;padding:0 !important;background:' + s.bg + ' !important;}' +
      'body{box-sizing:content-box !important;height:' + colH + 'px !important;width:auto !important;' +
        'max-width:none !important;min-width:0 !important;' +
        'margin:' + mt + 'px ' + mh + 'px ' + mb + 'px ' + mh + 'px !important;padding:0 !important;' +
        '-webkit-column-width:' + colW + 'px !important;column-width:' + colW + 'px !important;' +
        '-webkit-column-gap:' + (2 * mh) + 'px !important;column-gap:' + (2 * mh) + 'px !important;' +
        'column-fill:auto !important;overflow:visible !important;background:transparent !important;' +
        'color:' + s.fg + ' !important;line-height:' + s.lh + ' !important;' + font + '}' +
      'body *{color:' + s.fg + ' !important;background-color:transparent !important;' +
        'max-width:' + colW + 'px !important;' + font + '}' +
      'p,li,blockquote,dd,dt,div,span{line-height:inherit !important;}' +
      'a,a *{color:' + s.link + ' !important;text-decoration:none !important;}' +
      'img,svg,video,image{max-width:' + colW + 'px !important;max-height:' + colH + 'px !important;' +
        'object-fit:contain;-webkit-column-break-inside:avoid;break-inside:avoid;}' +
      'img{height:auto !important;}' +
      'pre{white-space:pre-wrap !important;}' +
      'table{max-width:' + colW + 'px !important;table-layout:auto;}';
  };

  HL.measure = function () {
    var W = HL.W || window.innerWidth;
    var m = document.getElementById('hl-end');
    if (!m) {
      m = document.createElement('span');
      m.id = 'hl-end';
      m.style.display = 'inline-block';
      m.style.width = '1px';
      m.style.height = '1px';
      document.body.appendChild(m);
    }
    // Measure with no page offset applied.
    document.body.style.transform = 'none';
    scroller().scrollLeft = 0;
    var x = m.getBoundingClientRect().left;
    var byMarker = Math.floor(x / W) + 1;
    var byWidth = Math.round(scroller().scrollWidth / W);
    var c = (isFinite(byMarker) && byMarker > 0) ? byMarker : byWidth;
    HL.count = Math.max(1, c || 1);
    return HL.count;
  };

  /* Pages are shown by sliding the body sideways. (Scrolling would be clamped short on
     the last page because the final column has no trailing gap.) */
  HL.go = function (p) {
    p = Math.max(0, Math.min(HL.count - 1, p));
    HL.page = p;
    document.body.style.transform = 'translateX(' + (-p * HL.W) + 'px)';
  };

  HL.next = function () {
    if (HL.page < HL.count - 1) { HL.go(HL.page + 1); Android.onPage(HL.page, HL.count); }
    else Android.onEdge(1);
  };

  HL.prev = function () {
    if (HL.page > 0) { HL.go(HL.page - 1); Android.onPage(HL.page, HL.count); }
    else Android.onEdge(-1);
  };

  HL.toPage = function (p) { HL.go(p); Android.onPage(HL.page, HL.count); };

  /* pos: fraction 0..1 through the chapter, or -1 for the last page. */
  HL.layout = function (s, pos) {
    HL.applyStyle(s);
    requestAnimationFrame(function () {
      requestAnimationFrame(function () {
        HL.measure();
        var p = pos < 0 ? HL.count - 1 : Math.round(pos * HL.count);
        HL.go(p);
        Android.onReady(HL.page, HL.count);
      });
    });
  };

  HL.init = function (s, pos, checkErrors) {
    if (checkErrors && document.getElementsByTagName('parsererror').length > 0) {
      Android.onParseError();
      return;
    }
    if (!document.body) {
      // Image-only or odd documents: still report so the reader doesn't stay blank.
      Android.onReady(0, 1);
      return;
    }
    var run = function () { HL.layout(s, pos); };
    if (document.fonts && document.fonts.ready) document.fonts.ready.then(run, run); else run();
  };

  window.HL = HL;
})();
