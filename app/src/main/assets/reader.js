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
    var FONTS = {
      literata: "'HL Literata', Georgia, serif",
      atkinson: "'HL Atkinson', sans-serif",
      serif: "Georgia, 'Noto Serif', serif",
      sans: "'Roboto', sans-serif"
    };
    var family = FONTS[s.font];
    var font = family ? 'font-family:' + family + ' !important;' : '';
    var F = 'https://appassets.androidplatform.net/assets/fonts/';
    var faces =
      "@font-face{font-family:'HL Literata';src:url('" + F + "Literata-VF.ttf');font-weight:200 900;font-style:normal;}" +
      "@font-face{font-family:'HL Literata';src:url('" + F + "Literata-Italic-VF.ttf');font-weight:200 900;font-style:italic;}" +
      "@font-face{font-family:'HL Atkinson';src:url('" + F + "AtkinsonHyperlegible-Regular.ttf');font-weight:400;font-style:normal;}" +
      "@font-face{font-family:'HL Atkinson';src:url('" + F + "AtkinsonHyperlegible-Bold.ttf');font-weight:700;font-style:normal;}" +
      "@font-face{font-family:'HL Atkinson';src:url('" + F + "AtkinsonHyperlegible-Italic.ttf');font-weight:400;font-style:italic;}" +
      "@font-face{font-family:'HL Atkinson';src:url('" + F + "AtkinsonHyperlegible-BoldItalic.ttf');font-weight:700;font-style:italic;}";
    var align = s.justify
      ? 'p,li,blockquote,dd{text-align:justify !important;-webkit-hyphens:auto;hyphens:auto;}'
      : '';
    st.textContent = faces +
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
      'table{max-width:' + colW + 'px !important;table-layout:auto;}' +
      '.hl-speaking{background-color:rgba(224,168,0,0.28) !important;}' + align;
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

  /* Read aloud: text blocks from the current page to the end of the chapter,
     each with the page it starts on. */
  HL.blocks = [];
  HL.speechText = function () {
    var sel = 'p,h1,h2,h3,h4,h5,h6,li,blockquote,dd,dt,pre,figcaption,td';
    var nodes = Array.prototype.slice.call(document.body.querySelectorAll(sel));
    // Skip containers whose text is read through a child block.
    nodes = nodes.filter(function (n) { return !n.querySelector(sel); });
    var off = HL.page * HL.W;
    var out = [];
    HL.blocks = [];
    nodes.forEach(function (n) {
      var t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!t) return;
      var r = n.getBoundingClientRect();
      var p = Math.floor((r.left + off) / HL.W);
      if (p < HL.page && Math.floor((r.right - 1 + off) / HL.W) < HL.page) return;
      HL.blocks.push(n);
      out.push({ t: t, p: Math.max(p, HL.page) });
    });
    return JSON.stringify(out);
  };
  HL.speak = function (i, page) {
    var old = document.querySelector('.hl-speaking');
    if (old) old.classList.remove('hl-speaking');
    var n = HL.blocks[i];
    if (n) n.classList.add('hl-speaking');
    if (page !== HL.page && page >= 0) HL.toPage(page);
  };
  HL.stopSpeaking = function () {
    var old = document.querySelector('.hl-speaking');
    if (old) old.classList.remove('hl-speaking');
  };

  window.HL = HL;
})();
