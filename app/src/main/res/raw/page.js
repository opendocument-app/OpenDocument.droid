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
 * across the middle of the screen, or -1. The page's own default does not see a pinch zoom, and
 * would delete a slide the user cannot see.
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

/**
 * Of a workbook, on paper too, only the sheet on screen. The `page` of `odr.preparePrint` ends with
 * the first preview, and the print dialog renders again for another paper.
 */
function printCurrentSheetOnly() {
  if (document.getElementById('odr-app-print')) return;
  var s = document.createElement('style');
  s.id = 'odr-app-print';
  s.textContent =
    '@media print { .odr-page:not(.odr-page-current) { display: none !important } }';
  document.head.appendChild(s);
}

function slideLayouts() {
  if (!(window.odr && odr.editing && odr.editing.slideLayouts)) return null;
  return {names: odr.editing.slideLayouts(), usual: odr.editing.usualSlideLayout()};
}

function insertSlideAfterCurrent(layout) {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  return i >= 0 && odr.editing.insertSlide({layout: layout, index: i + 1});
}

function removeCurrentSlide() {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  return i >= 0 && odr.editing.removeSlide({page: i});
}

/** Nothing past either end. */
function moveCurrentSlide(by) {
  if (!(window.odr && odr.editing)) return false;
  var i = currentSlide();
  var to = i + by;
  if (i < 0 || to < 0 || to >= odr.getPageCount()) return false;
  return odr.editing.moveSlide({page: i, index: to});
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

/** Whether an insert has a place to go to. The pen goes down, or the next tap would draw. */
function hasCaret() {
  if (odr.editing.getTool()) odr.editing.setTool(null);
  return odr.editing.hasCaret();
}

/** A null [pen] leaves the pen as it is. */
function pressDrawTool(tool, pen, isRecolored) {
  var e = window.odr && odr.editing;
  if (!e) return;
  if (pen) e.setPen(pen);
  if (!isRecolored) e.setTool(e.getTool() === tool ? null : tool);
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
 * keeps a word composed for as long as the caret is in it, so the `composing` of `odr.getActivity`
 * would hold up every checkpoint. The first call starts watching.
 */
function isTakingInput() {
  if (window.odrAppComposed === undefined) {
    window.odrAppComposed = 0;
    ['compositionstart', 'compositionupdate', 'compositionend'].forEach(function (name) {
      document.addEventListener(name, function () {
        window.odrAppComposed = name === 'compositionend' ? 0 : Date.now();
      }, true);
    });
  }
  var isPressed = !!(window.odr && odr.getActivity && odr.getActivity().pressed);
  return isPressed || Date.now() - window.odrAppComposed < 1500;
}

/** The names of a workbook's sheets, and the one shown. */
function sheets() {
  if (!window.odr || !odr.editing) return null;
  return {names: odr.editing.sheetNames(), shown: odr.getPage()};
}

/** A turn to the sheet that shows would scroll it to its top. */
function showPage(index) {
  if (!window.odr || !odr.setPage || odr.getPage() === index) return;
  odr.setPage(index);
}

/** The pages or slides, the current one, and the unsaved operations of a presentation. */
function pages() {
  if (!window.odr || !odr.getPages) return null;

  var all = odr.getPages();
  var kept = odr.annotation ? odr.annotation.getPages() : null;
  if (kept && kept.length !== all.length) kept = null;

  var operations = '';
  if (!kept && odr.editing) {
    operations = odr.editing.getOperations();
    if (!JSON.parse(operations).ops.length) operations = '';
  }

  var ratio = 0.707;
  var unnamed = 0;
  return {
    current: odr.getPage() || 0,
    operations: operations,
    pages: all.map(function (page, i) {
      if (page.width && page.height) ratio = page.width / page.height;
      var k = kept && kept[i];
      return {
        // a blank page has no id, and one is like another
        id: page.id === null ? 'unnamed' + unnamed++ : String(page.id),
        source: k ? (k.blank ? -1 : k.page) : i,
        turn: k ? ((k.rotate % 360) + 360) % 360 : 0,
        ratio: ratio
      };
    })
  };
}
