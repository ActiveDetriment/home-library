/*
 * Home Library EPUB layout. Injected into every chapter by EpubReader.kt.
 *
 * Two modes:
 *  - pages:  the chapter is laid out in screen-sized CSS columns and pages are "turned"
 *            by sliding the body sideways one screen width at a time.
 *  - scroll: the chapter is one long page you scroll up and down, like a web page.
 *
 * Talks back to Kotlin through window.Android.
 */
(function () {
  if (window.HL && window.HL.installed) return;
  var HL = { installed: true, page: 0, count: 1, W: 0, H: 0, scroll: false, lastFrac: -1 };

  function scroller() { return document.scrollingElement || document.documentElement; }

  HL.applyStyle = function (s) {
    var st = document.getElementById('hl-style');
    if (!st) {
      st = document.createElement('style');
      st.id = 'hl-style';
      (document.head || document.documentElement).appendChild(st);
    }
    HL.scroll = !!s.scroll;
    // Use the page size the app measured; the browser's own idea of its width can be wrong
    // on some phones, which pushes text off the right edge.
    var W = Math.floor(s.vw || window.innerWidth), H = Math.floor(s.vh || window.innerHeight);
    HL.W = W; HL.H = H;
    var mh = s.mh, mt = s.mt, mb = s.mb;
    var colW = W - 2 * mh - (HL.shrink || 0);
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
    var sizing =
      'html{font-size:' + s.fs + 'px !important;-webkit-text-size-adjust:none !important;text-size-adjust:none !important;}' +
      'body{font-size:1rem !important;}' +
      /* Never let paragraph text be smaller than the chosen size. */
      'p,li,blockquote,dd,dt{font-size:max(1em, 0.95rem) !important;}';
    var common = sizing +
      'body *{color:' + s.fg + ' !important;background-color:transparent !important;' +
        'max-width:100% !important;box-sizing:border-box !important;' + font + '}' +
      /* Books often give blocks a fixed width, or width:100% plus a margin, which pushes text
         off the edge of the page. Let every text block fit the page instead. */
      'div,p,section,article,aside,header,footer,main,nav,blockquote,figure,figcaption,' +
        'h1,h2,h3,h4,h5,h6,ul,ol,li,dl,dt,dd,pre,table,center{' +
        'width:auto !important;min-width:0 !important;float:none !important;' +
        'position:static !important;white-space:normal;}' +
      'pre{white-space:pre-wrap !important;}' +
      'p,li,blockquote,dd,dt,div,span{line-height:inherit !important;}' +
      'a,a *{color:' + s.link + ' !important;text-decoration:none !important;}' +
      'img,svg,video,image{max-width:' + colW + 'px !important;max-height:' + colH + 'px !important;' +
        'object-fit:contain;-webkit-column-break-inside:avoid;break-inside:avoid;}' +
      'img{height:auto !important;}' +
      'pre{white-space:pre-wrap !important;}' +
      'table{max-width:' + colW + 'px !important;table-layout:auto;}' + align;

    if (HL.scroll) {
      st.textContent = faces +
        'html{width:' + W + 'px !important;max-width:' + W + 'px !important;overflow-x:hidden !important;overflow-y:auto !important;' +
          'margin:0 !important;padding:0 !important;background:' + s.bg + ' !important;}' +
        'body{box-sizing:border-box !important;width:' + W + 'px !important;height:auto !important;' +
          'max-width:none !important;min-width:0 !important;' +
          'margin:0 !important;padding:' + mt + 'px ' + (mh + (HL.shrink || 0)) + 'px ' + (mb + 40) + 'px ' + mh + 'px !important;' +
          '-webkit-column-width:auto !important;column-width:auto !important;columns:auto !important;' +
          'overflow:visible !important;background:transparent !important;transform:none !important;' +
          'color:' + s.fg + ' !important;line-height:' + s.lh + ' !important;' + font + '}' + common;
    } else {
      st.textContent = faces +
        'html{height:' + H + 'px !important;width:' + W + 'px !important;overflow:hidden !important;' +
          'margin:0 !important;padding:0 !important;background:' + s.bg + ' !important;}' +
        'body{box-sizing:content-box !important;height:' + colH + 'px !important;width:' + colW + 'px !important;' +
          'max-width:none !important;min-width:0 !important;' +
          'margin:' + mt + 'px ' + (W - colW - mh) + 'px ' + mb + 'px ' + mh + 'px !important;padding:0 !important;' +
          '-webkit-column-width:' + colW + 'px !important;column-width:' + colW + 'px !important;' +
          '-webkit-column-gap:' + (W - colW) + 'px !important;column-gap:' + (W - colW) + 'px !important;' +
          'column-fill:auto !important;overflow:visible !important;background:transparent !important;' +
          'color:' + s.fg + ' !important;line-height:' + s.lh + ' !important;' + font + '}' + common;
    }
  };

  // ------------------------------------------------------------------ pages mode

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

  // ------------------------------------------------------------------ scroll mode

  function scrollMax() { return Math.max(0, scroller().scrollHeight - window.innerHeight); }

  function reportScroll(force) {
    var max = scrollMax();
    var y = scroller().scrollTop;
    var frac = max <= 0 ? 0 : Math.min(1, y / max);
    var atTop = y <= 4;
    var atEnd = y >= max - 4;
    if (!force && Math.abs(frac - HL.lastFrac) < 0.004 && !atEnd && !atTop) return;
    HL.lastFrac = frac;
    Android.onScroll(frac, atTop, atEnd);
  }

  var scrollTimer = null;
  window.addEventListener('scroll', function () {
    if (!HL.scroll) return;
    if (scrollTimer) return;
    scrollTimer = setTimeout(function () { scrollTimer = null; reportScroll(false); }, 150);
  }, { passive: true });

  /* In scroll mode the WebView gets the touches, so taps are reported from here.
     Links are ignored. */
  document.addEventListener('click', function (e) {
    if (!HL.scroll) return;
    e.preventDefault();
    e.stopPropagation();
    Android.onTap(e.clientX / window.innerWidth, e.clientY / window.innerHeight);
  }, true);

  function scrollStep(dir) {
    var se = scroller();
    var max = scrollMax();
    var y = se.scrollTop;
    if (dir > 0 && y >= max - 4) { Android.onEdge(1); return; }
    if (dir < 0 && y <= 4) { Android.onEdge(-1); return; }
    se.scrollTop = y + dir * Math.round(window.innerHeight * 0.85);
    reportScroll(true);
  }

  // ------------------------------------------------------------------ shared

  HL.next = function () {
    if (HL.scroll) { scrollStep(1); return; }
    if (HL.page < HL.count - 1) { HL.go(HL.page + 1); Android.onPage(HL.page, HL.count); }
    else Android.onEdge(1);
  };

  HL.prev = function () {
    if (HL.scroll) { scrollStep(-1); return; }
    if (HL.page > 0) { HL.go(HL.page - 1); Android.onPage(HL.page, HL.count); }
    else Android.onEdge(-1);
  };

  /* Go to a position: fraction 0..1 through the chapter. */
  HL.toFraction = function (f) {
    if (HL.scroll) {
      scroller().scrollTop = Math.round(f * scrollMax());
      reportScroll(true);
    } else {
      HL.go(Math.round(f * HL.count));
      Android.onPage(HL.page, HL.count);
    }
  };

  HL.toPage = function (p) { HL.go(p); Android.onPage(HL.page, HL.count); };

  /* How many pixels the widest line sticks out past the right margin (0 = fits). */
  HL.overflow = function () {
    var W = HL.W, worst = 0, r = document.createRange();
    var limit = W - HL.margin + 1;
    var els = document.body.querySelectorAll('p,li,h1,h2,h3,h4,h5,h6,blockquote,dd,dt,div,span');
    for (var i = 0; i < els.length && i < 400; i++) {
      r.selectNodeContents(els[i]);
      var rects = r.getClientRects();
      for (var j = 0; j < rects.length; j++) {
        var q = rects[j];
        if (q.width === 0) continue;
        // Position within its own page/column.
        var right = HL.scroll ? q.right : (q.right - Math.floor(q.left / W) * W);
        if (right - limit > worst) worst = right - limit;
      }
    }
    return Math.ceil(worst);
  };

  /* pos: fraction 0..1 through the chapter, or -1 for the end. */
  HL.layout = function (s, pos, retry) {
    if (!retry) HL.shrink = 0;
    HL.margin = s.mh;
    HL.applyStyle(s);
    requestAnimationFrame(function () {
      requestAnimationFrame(function () {
        if (!HL.scroll) document.body.style.transform = 'none';
        // Safety net: if text still sticks out (odd book styles), narrow the text and lay out again.
        var over = HL.overflow();
        if (over > 1 && (retry || 0) < 3) {
          HL.shrink = (HL.shrink || 0) + over;
          HL.layout(s, pos, (retry || 0) + 1);
          return;
        }
        if (Android.onLayoutInfo) {
          Android.onLayoutInfo('page ' + HL.W + 'px, browser ' + window.innerWidth + 'px, narrowed ' + (HL.shrink || 0) + 'px');
        }
        if (HL.scroll) {
          HL.page = 0; HL.count = 1;
          document.body.style.transform = 'none';
          var max = scrollMax();
          scroller().scrollTop = pos < 0 ? max : Math.round(pos * max);
          Android.onReady(0, 1);
          reportScroll(true);
        } else {
          HL.measure();
          var p = pos < 0 ? HL.count - 1 : Math.round(pos * HL.count);
          HL.go(p);
          Android.onReady(HL.page, HL.count);
        }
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
