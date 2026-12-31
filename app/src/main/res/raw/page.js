// What the app asks of a page beyond the calls of odr itself. PageScript.kt puts all of it around
// each call, so nothing here has to wait for the page to load. State between calls is on `window`,
// under names that start with odrApp.

/** The pages or slides of the document, in order. */
function pageElements() {
  return Array.prototype.slice.call(document.querySelectorAll('.odr-pages > [data-odr-page]'));
}

/** The part of the page on screen: a zoomed page shows less than the window. */
function screenPart() {
  var v = window.visualViewport;
  var top = v ? v.offsetTop : 0;
  return {top: top, height: v ? v.height : innerHeight};
}

/**
 * The slide a slide tool acts on: the one holding the selection while it is on screen, else the one
 * across the middle of the screen, or -1. The page's own default keeps a selection that was
 * scrolled away from, which would delete a slide the user cannot see.
 */
function currentSlide() {
  var all = pageElements();
  var part = screenPart();
  var middle = part.top + part.height / 2;

  function isShown(e) {
    var r = e.getBoundingClientRect();
    return r.bottom > part.top && r.top < part.top + part.height;
  }
  function isAcrossMiddle(e) {
    var r = e.getBoundingClientRect();
    return r.top <= middle && r.bottom >= middle;
  }

  var s = getSelection();
  if (s && s.rangeCount) {
    var n = s.getRangeAt(0).startContainer;
    var e = n.nodeType === 1 ? n : n.parentElement;
    var selected = all.indexOf(e && e.closest('[data-odr-page]'));
    if (selected >= 0 && isShown(all[selected])) return selected;
  }

  var across = all.findIndex(isAcrossMiddle);
  return across >= 0 ? across : all.findIndex(isShown);
}

/** The first slide shown to its middle, else the one across the middle of the screen, or -1. */
function firstSlideShown() {
  var part = screenPart();
  var slides = pageElements().map(function (e) { return e.getBoundingClientRect(); });
  var i = slides.findIndex(function (r) {
    var middle = (r.top + r.bottom) / 2;
    return middle >= part.top && middle <= part.top + part.height;
  });
  return i >= 0 ? i : slides.findIndex(function (r) {
    return r.bottom >= part.top + part.height / 2;
  });
}

/** Null is a page still loading; a show that throws has covered the page already. */
function startSlideShow(from, keepsRunning) {
  if (!window.odr || !odr.presentation) return null;
  // a page that finishes loading under its show would start it over
  if (keepsRunning && odr.presentation.state()) return true;
  try {
    return odr.presentation.start(from);
  } catch (e) {
    console.error(e);
    return false;
  }
}

/** During an edit a swipe may also be a stroke of a pen, or the end of a selection. */
function turnPageUnlessMarking(by) {
  if (!window.odr || !odr.setPage || !getSelection().isCollapsed) return;
  if (odr.annotation && odr.annotation.getTool()) return;
  if (odr.editing && odr.editing.getTool && odr.editing.getTool()) return;
  odr.setPage(odr.getPage() + by);
}

/** Of a workbook, on paper too, only the sheet on screen. */
function printCurrentSheetOnly() {
  if (document.getElementById('odr-app-print')) return;
  var s = document.createElement('style');
  s.id = 'odr-app-print';
  s.textContent =
    '@media print { .odr-page:not(.odr-page-current) { display: none !important } }';
  document.head.appendChild(s);
}

function insertSlideAfterCurrent(layout) {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  return i >= 0 && odr.editing.insertSlide({layout: layout, index: i + 1});
}

/** Answers 'only' for the only slide, which is left. */
function removeCurrentSlide() {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  if (i < 0) return false;
  if (pageElements().length < 2) return 'only';
  return odr.editing.removeSlide({page: i});
}

/** Keeps the slide in view. Nothing past either end. */
function moveCurrentSlide(by) {
  if (!(window.odr && odr.editing)) return false;
  var all = pageElements();
  var i = currentSlide();
  var to = i + by;
  if (i < 0 || to < 0 || to >= all.length) return false;
  var moved = odr.editing.moveSlide({page: i, index: to});
  all[i].scrollIntoView({block: 'nearest'});
  return moved;
}

function insertTextBoxOnCurrentSlide() {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  if (i < 0 || !odr.editing.insertTextBox({page: i})) return false;
  document.body.focus({preventScroll: true});
  return true;
}

function insertPictureOnCurrentSlide(picture) {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  if (i < 0) return false;
  picture.page = i;
  return odr.editing.insertImage(picture);
}

/** The selection goes as a picker or a dialog opens over the page. */
function keepSelection() {
  var s = getSelection();
  window.odrAppRange = s.rangeCount ? s.getRangeAt(0).cloneRange() : null;
}

function restoreSelection() {
  if (window.odrAppRange && !getSelection().rangeCount) {
    getSelection().addRange(window.odrAppRange);
  }
  window.odrAppRange = null;
}

function insertPictureAtSelection(picture) {
  restoreSelection();
  return odr.editing.insertImage(picture);
}

function insertCommentAtSelection(comment) {
  restoreSelection();
  return odr.editing.insertComment(comment);
}

/** Whether there is a caret. Without one the pen goes down, as it takes the caret away. */
function hasCaret() {
  if (getSelection().rangeCount) return true;
  if (odr.editing.getTool()) odr.editing.setTool(null);
  return false;
}

/** Answers the tool left armed. A null [pen] leaves the pen as it is. */
function pressDrawTool(tool, pen, isRecolored) {
  var e = window.odr && odr.editing;
  if (!e) return null;
  if (pen) e.setPen(pen);
  if (!isRecolored) e.setTool(e.getTool() === tool ? null : tool);
  return e.getTool();
}

/** Answers the tool left armed. */
function armStamp(strokes, color, width, toggles) {
  var a = window.odr && odr.annotation;
  if (!a) return null;
  a.setStamp({strokes: strokes});
  if (toggles) {
    a.press('stamp', {color: color, width: width});
  } else {
    a.setColor(color);
    a.setWidth(width);
    a.setTool('stamp');
  }
  return a.getTool();
}

/**
 * Whether a pointer is down on the page, or a composition changed a moment ago. An Android keyboard
 * keeps a word composed for as long as the caret is in it, so an older one is not waited for. The
 * first call starts watching.
 */
function isTakingInput() {
  var w = window.odrAppInput;
  if (!w) {
    w = window.odrAppInput = {composed: 0, down: 0};
    var on = function (names, act) {
      names.forEach(function (name) { document.addEventListener(name, act, true); });
    };
    on(['compositionstart', 'compositionupdate'], function () { w.composed = Date.now(); });
    on(['compositionend'], function () { w.composed = 0; });
    on(['pointerdown'], function () { w.down = Date.now(); });
    on(['pointerup', 'pointercancel'], function () { w.down = 0; });
  }
  return Date.now() - w.composed < 1500 || Date.now() - w.down < 20000;
}

/** The names of a workbook's sheets, and the one shown. */
function sheets() {
  if (!window.odr || !odr.editing) return null;
  return {names: odr.editing.sheetNames(), shown: odr.getPage()};
}

/**
 * A turn to the sheet that shows would scroll it to its top, and the editor of an open cell would
 * stay over the other sheet.
 */
function showPage(index) {
  if (!window.odr || !odr.setPage || odr.getPage() === index) return;
  if (document.activeElement) document.activeElement.blur();
  odr.setPage(index);
}

/**
 * The pages or slides, the current one, and the unsaved operations of a presentation. An element
 * keeps its id, also where an undo puts it back.
 */
function pages() {
  if (!window.odr) return null;

  var all = document.querySelectorAll('.odr-pages > [data-odr-page]');
  if (!all.length) all = document.querySelectorAll('.odr-page');

  var editing = odr.editing;
  var hasSlides = editing && editing.slideLayouts && editing.slideLayouts().length;
  var kept =
    odr.annotation && odr.annotation.getPages && !hasSlides ? odr.annotation.getPages() : null;
  if (kept && kept.length !== all.length) kept = null;

  var operations = '';
  if (!kept && editing && editing.getOperations) {
    operations = editing.getOperations();
    if (!JSON.parse(operations).ops.length) operations = '';
  }

  var ratio = 0.707;
  return {
    current: odr.getPage() || 0,
    operations: operations,
    pages: Array.prototype.map.call(all, function (e, i) {
      window.odrAppPages = window.odrAppPages || 0;
      if (!e.odrAppPage) e.odrAppPage = ++window.odrAppPages;
      if (e.offsetHeight) ratio = e.offsetWidth / e.offsetHeight;
      var k = kept && kept[i];
      return {
        id: e.odrAppPage,
        source: k ? (k.blank ? -1 : k.page) : i,
        turn: k ? ((k.rotate % 360) + 360) % 360 : 0,
        ratio: ratio
      };
    })
  };
}

function enableEditing() {
  if (!window.odr || !odr.editing) return;
  odr.editing.enable();
  reportTableCaret();
}

/** Says whether the caret of a text is in a table: now, and when it goes into one or out of it. */
function reportTableCaret() {
  if (!odr.editing.supports('insertTableRow')) return;

  function report(isFirst) {
    var s = getSelection();
    var n = s && s.anchorNode;
    var e = n && (n.nodeType === 1 ? n : n.parentElement);
    var inside = !!(e && e.closest('td'));
    if (!isFirst && inside === window.odrAppTableCaret.inside) return;
    window.odrAppTableCaret.inside = inside;
    odrHost.postMessage(JSON.stringify({type: 'tableCaret', detail: {inside: inside}}));
  }

  if (!window.odrAppTableCaret) {
    window.odrAppTableCaret = {inside: false};
    document.addEventListener('selectionchange', function () { report(false); });
  }
  report(true);
}
