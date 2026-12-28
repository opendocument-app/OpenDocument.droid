# Changelog

User-facing changes since 4.6, including what the app takes from the OpenDocument core.

Add an entry to [`changelog.d`](changelog.d/README.md) in the pull request that makes the
change. Before a release, a pull request runs `scripts/changelog.py cut <version>`, which
writes the entries here under the version. The release run makes the section the body of the
GitHub release, and refuses a version without one. `scripts/store-copy.py` writes Play's
"What's new" from the same section, under 500 characters per locale.

## 4.31.0

- See all pages of a PDF, all slides or all sheets at once, and jump to one.
- Pro: move, turn, add and delete the pages of a PDF, and move, add and delete slides and sheets
  there.
- Password-protected documents can be edited, and keep their password when saved.
- New editing tools: lists, indents, fonts, superscript and subscript, pictures, tables and comments.
- Draw and erase in texts, slides and spreadsheets, and erase marks in a PDF.
- Add, move and delete the sheets of a spreadsheet at their tabs.
- The editing tools have the same order everywhere, and fold into groups on a phone.
- A tap on Text color shows the colors to pick from.
- A slide's text box can be moved and resized by touch.
- Pasted text keeps its formatting in text documents and on slides.
- Pictures, tables and comments ask for the cursor before you pick or type something.
- An edit that cannot be saved no longer keeps the other edits from being saved.
- What you undo in a PDF can be redone.
- Scanned PDFs open much faster.
- A damaged page of a PDF stays in the document, with what of it can still be read.
- A slide show no longer starts over when its slides finish loading.

## 4.30.0

- Save writes your edits back into the file you opened, where the app or storage it came from
  allows that. Elsewhere it still asks where to save.
- Text size in the reader's menu and in Settings makes the letters of a text document bigger
  or smaller, and wraps the lines to fit the screen. It starts at your phone's font size.
- Sign a PDF: draw your signature once, then place it with the Signature tool after Draw. You
  choose whether it is kept on this device only, also in your backups, or not at all.
- Present plays the transitions and animations of your slides, and no longer asks you to save
  first.
- "Page by page" also shows text documents one page at a time.
- A text box button in the slide tools puts a new text box on the slide you are on.
- The app is now also in Traditional Chinese, Dutch, Greek, Finnish, Indonesian, Hungarian,
  Ukrainian and Romanian.
- A save that fails in Nextcloud or another cloud storage app no longer leaves an empty file
  there.
- Password-protected xlsx and pptx files can no longer be edited for now, because saving one
  removed its password.
- Text typed on the on-screen keyboard into an empty line, or over a selection with mixed
  formatting, is no longer missing from the saved file.
- A text document left while its pages were still being laid out opens again where you were.
- A spreadsheet reopens at the sheet you left it on, even if you leave it right after switching.
- Adding or removing rows and columns keeps formulas on other sheets right.
- A damaged PDF loses only its broken parts, not the whole page or document.
- Line spacing set in percent is as wide as in office apps.
- New documents open in OpenOffice without a warning.
- The size shown under the text size tool is no longer cut off when your phone uses a large font.

## 4.29.0

- Save includes changes left on the page after closing the editor. Changing page borders or the
  theme, and opening a file from another app, now ask about unsaved changes first.
- Opening a document during a reload no longer takes you to the previous document's sheet or page.
- Removing the last document during a search brings back New document.
- Tapping Print twice while a document loads no longer leaves it light in a dark app.
- The free app no longer crashes on a phone when Aa is tapped in the edit tools.
- Leaving a slide show and opening another file right away no longer fails.
- Keep documents light now keeps a text document light when the app is dark.
- On some older Android versions, a presentation reopened one slide before the one it was left on.
  It now opens at that slide.
- A PDF whose fonts keep a letter's width out of the usual place no longer draws its letters on
  top of each other.
- A double-tap zooms in and out smoothly instead of jumping, and stays at the tapped spot where
  animations are turned off.
- A page shown alone stands in the middle of the screen instead of at the top: in "Page by page",
  and in a document of one page.
- Large old Office files (.doc, .xls, .ppt) and encrypted ones open much faster.
- Text a document hides stays hidden, and tables keep their column widths.
- On older Android versions, runs of spaces keep their width, and a PDF title filled with a picture
  shows.
- A text document opens at the line it was left at, and keeps that line when its page borders are
  turned on or off.
- A print waits for the fonts and pictures of the document, and a password-protected PDF starts on
  its own paper size.
- A swipe turns the page of a PDF shown page by page while it is edited, too.

## 4.28.0

- "Page by page" in a PDF's menu shows one page at a time, as a book or a score is read: tap the
  right or left side, swipe sideways, or press the volume keys to turn the page. The switch is
  remembered for every PDF.
- Present shows a presentation as a slide show: full screen and landscape, one slide at a time.
  Tap the right or left side, swipe, or press the volume keys for the next or previous slide.
  Back ends it at the slide you are on.
- A recent document opens where you left it.
- Slides can be added, deleted and moved while editing a presentation. In the free app this is a
  Pro feature once the trial is over.
- Double-tap a document to zoom in where you tapped, and double-tap again to fit it back to the
  screen.
- A password-protected document shows Edit dimmed instead of no Edit at all. A tap says that
  such documents cannot be edited yet.
- Search in a document opens where its button is: a bar along the bottom that rides on the keyboard,
  with the count ("2 of 3", or "No match"), up, down and close. Enter goes to the next match.
- TalkBack says "Bold, Pro" for a Pro tool in the free app, as VoiceOver does on iPhone.
- The alignment buttons are called Left, Center, Right and Justify, as on iPhone.
- Ad privacy settings is always in the free app's settings, also during the trial and with the pass.
  Where Google has no choices to offer, a tap says so.
- New has one switch for OpenDocument or Office, above its three rows, and keeps the last choice.
  Each row shows the ending it makes.
- The 7 free days of Pro say plainly that they are free and end by themselves, in every language.
  The translations got smaller fixes as well.
- The paid app is called OpenDocument Reader Pro, as on iPhone. Under the launcher icon the apps
  are ODR and ODR Pro, which fit there.
- RAR, tar and gzip archives open as a list of their files, as a zip does.
- TalkBack reads a picture's description, and skips a picture that has none.
- Old OpenOffice.org documents show all their content, and more damaged PDFs open.

## 4.27.0

- The edit tools fit the screen: highlight, text color, bold, italic and underline, then Aa for
  strikethrough, text size and alignment. A wide screen shows every tool in one row.
- The ad banner sits under the edit tools, as on iPhone.
- Home shows your documents as pictures, favorites first, with search. New creates a text
  document, spreadsheet or presentation, and the gear holds the settings. In the free app,
  New is a Pro feature once the trial is over.
- After an update with news, What's new shows what changed. Settings shows it again.
- The reader's menu is one sheet: file actions on top, then reading, then switches for the
  page's look.
- Text-To-Speech is now Read aloud. It starts right away, and Play and Pause are one button.
- The free app starts with 7 days of Pro: every editing tool and no ads. The days left show at
  home, in the reader and on the edit tools. Afterwards you choose: subscribe, get the Pro
  app, or support the app with ads.
- Text documents show as separate pages. "Show page borders" in the menu turns this off.
- Large PDFs take much less memory to open.
- Reading aloud starts where you are, highlights the words as they are spoken and scrolls along.
- Read aloud is only offered for files with text, not for images and archives.
- On Android 8 to 14, the status bar's clock and icons are dark over the light theme. They
  were white on white.
- The empty grid past a sheet's content also shows in OpenDocument spreadsheets (.ods).
- While typing, the page scrolls along with the cursor.
- PDFs no longer miss Cyrillic text or show overlapping words with some fonts.
- With a large system font, document text keeps its own size, so a PDF's words no longer run
  together or off the edge.
- A document ends above the gesture bar, so its last line can be scrolled clear of it.
- In Pro, a spreadsheet's formulas compute as you type, on Android WebView 74 and newer too.
  Where they cannot, in the free app and on older WebViews, a formula your edit made out of
  date is marked, and saving computes it again. A formula that reads a removed sheet shows
  #REF!.
- The colour palette's names are translated.
- In the free app, What's new waits for the ad consent form, and a launch that shows the form
  shows nothing else.
- The long-press menu at home says Share document, as the reader does.
- PDFs with other data before their header, and JPEG images that start with a colour profile,
  open.

## 4.26.0

- Recent documents show an icon for their file type.
- Text, highlight and cell colours offer a palette of 40 colours, plus the colours used
  recently and those in the document.
- Legacy Word (.doc) documents show their page size and margins, and their paragraph styles,
  alignment, indents and spacing.
- A spreadsheet's grid goes on past its content, and editing reaches the empty cells there.
- Word tables with a fixed layout keep their column widths, and Word text uses the
  document's theme fonts.
- Excel cell borders show their weight and pattern.
- PowerPoint placeholders take their position, size and font from their slide layout.
- While editing, text boxes show a dashed outline; on a slide, the one being typed in is
  outlined solid and an empty one says "Add text".
- Messages at the bottom of the screen stay clear of the navigation bar and the keyboard.
- The "Printing…" message shows once instead of sliding in again every second.

## 4.25.0

- Text documents show their page headers and footers when pages are on, and number headings
  and lists as LibreOffice does.
- Shapes and slides show their gradients, patterns, background pictures, shadows and Fontwork
  text.
- Slides no longer show "Click to edit" placeholders from their master.
- When the system blocks the app's Network permission, as GrapheneOS can, the app says so and
  opens its settings. Documents never leave the device.

## 4.24.0

- Free edition: a yearly subscription removes the ads and turns on all Pro features. "Support
  the app" on the home screen and in the document offers it, next to the Pro app for a single
  payment. A Pro tool in the free edition offers it too.
- Password-protected Word, Excel and PowerPoint files from Office 2010 and later open with
  their password. So do password-protected doc, xls and ppt files, and Pages, Numbers and
  Keynote files.
- An xls sheet with a chart keeps its cell values and its size.
- Search no longer breaks on a long document with many matches.
- Pro: typed formulas work again on devices with an older WebView.

## 4.23.0

- Long text files, PDFs, spreadsheets and presentations open much faster, because the app
  lays out only the part near the screen, and renders a PDF page only when you scroll near it.
- Images in long documents load when you scroll near them.
- Search finds every match in a long document, also far from the screen. It ignores case
  and accents, so "cafe" finds "Café".
- A font that the device does not have falls back to one of the same kind, for example a
  sans-serif font for Calibri.
- Spaces between words in Word documents no longer go missing.
- Pro: type formulas into spreadsheet cells. Formula results update as you edit, and
  function names show in the language of the document, for example `SUMME` in German.
- Saving a spreadsheet computes array formulas, `NOW`, `TODAY`, `OFFSET`, `INDIRECT`, and
  formulas that refer to each other where the document allows it.
- Excel dates in the short formats show as Excel shows them.
- The app no longer crashes when it closes while a document has unsaved edits.
- A protected file that the app cannot open says so, and offers to open it in another app.

## 4.22.1

- The app is small again. 4.22.0 was more than ten times larger, because its build left
  debug data in the native libraries.

## 4.22.0

- The app offers to open any file again. Turn this off under Settings.
- Word, Excel and PowerPoint files that a mail or file app labels the old way offer to open
  in the app again.
- A PDF prints as the file itself, one page to a sheet. A PDF with a password or with
  unsaved marks prints from the screen as before.
- Printing starts on the paper and orientation of the document, for example A4 or a
  landscape slide.
- Rows and columns of a spreadsheet can be inserted and deleted.
- A CSV file can be edited and saved.
- Saving a spreadsheet computes again the formulas that an edit made out of date.
- Read aloud uses the language of the document, where a voice for it is installed.
- A printed document has one page on each sheet, without the grey background, and a dark
  document prints in light colors.
- PDF images with transparency show correctly, and PDF text in small capitals can be
  found and copied.

## 4.21.0

- Spreadsheet cells can be formatted: fill, bold, italic, underline, strikethrough,
  text color, size and alignment.
- Paragraphs in a document can be aligned left, center, right or justified.
- A space typed into a document or a cell shows, and saving no longer turns spaces
  into no-break spaces.
- Spreadsheet fills show their real colors, and keep them in night mode.
- A document no longer loads images from the internet, and only a web link leaves it.
- In the free edition, the free tool comes first in the editing tools, so a small screen
  shows it.

## 4.20.1

- A selection in a PDF covers the spaces between words, and no longer drifts to the
  right along a line.
- Dragging a selection in a PDF over blank space or a link no longer jumps to the
  start or the end of the page.
- A drawing on a PDF lands where the finger went when the page is zoomed to fit.
- More PDFs open: some that failed before now open, a scanned page stored as a fax
  shows where it used to be blank, and the text of a PDF made by an old Ghostscript
  shows.
- A scanned PDF opens faster.
- A Markdown file keeps side margins, like other documents, when the margins are on.
- 4.20.0 was held before it reached the store, so its changes reach the store here.

## 4.20.0

- Editing reaches PowerPoint files, spreadsheet cells and plain text files, has undo and
  redo, and no longer loads the document again, so the page stays where it was.
- The editing tools are one row of buttons. A tap does the one thing the tool is for,
  and holding a tool opens the colours it applies.
- Highlighting is free, in documents and in PDFs alike. Pro adds the rest: bold, italic,
  colours and text size, starting and joining paragraphs, and a PDF's underline, strike
  out, squiggly underline and drawing.
- A PDF's marking tool stays on when it is tapped with nothing selected, so marking one
  passage after another takes a single drag each.
- Selecting text in a PDF no longer hides the words it selects, and the selection can be
  adjusted from both of its ends.
- A PDF's underline and squiggle hang below the text rather than crossing it, and a mark
  covers the whole of what was selected rather than breaking apart at every word.
- A PDF page far wider than the screen can be zoomed out until it fits. It used to stop
  part of the way and scroll sideways.
- A spreadsheet cell takes one tap to edit.
- Leaving the edit mode with unsaved changes asks whether to save or discard them.
- Word files show a text's shading, and text that is both underlined and struck through
  shows both lines.
- A spreadsheet too big to show in full says so, and names how many of its rows
  and columns are on screen. It used to stop without a word.
- How much of a sheet is shown follows the device's memory now, rather than one
  number for every phone. A big sheet used to take the app past what the phone
  could hold and fail to open at all.

## 4.19.1

- The app no longer closes when the screen is rotated while an advertisement is
  on screen. 4.19.0 was held before release for this, so its changes reach the
  store here.

## 4.19.0

- Charts in OpenDocument files are drawn from the chart itself - bar, line,
  area, scatter, pie and ring, with their titles, legends, axes and colours -
  rather than from the flat picture saved beside it.
- Shapes in OpenDocument drawings and presentations appear as the shapes they
  are, and where the file puts them. Arrows, stars, callouts, curves,
  connectors, ellipses and measures used to come out as plain rectangles or not
  at all, and a rotated or mirrored one sat square.
- Pictures and charts stored as Windows metafiles draw: their lines, curves,
  gradients, bitmaps and labels, each in the encoding the file names. Such an
  image used to be an empty frame, or a table's rules a row of floating numbers.
- A floating picture in a Word document floats where it was anchored, with the
  text wrapping around it, instead of sitting in the line.
- A Word table's own borders are drawn, and at the thickness the file asks for
  rather than four times it. A table cell's content starts at the top of the
  cell, as Word and OpenDocument show it.
- A manual page break starts a new page, on screen and in print.
- Lines in a PDF are drawn at the width the file sets. A PDF from Canva had
  every stroke at the same weight, whatever it was meant to be.
- Spreadsheets open in about half the memory, and two more of them open at all:
  a sheet whose repeated cells claimed billions of positions, and one with a
  merged range naming more cells than the sheet has.
- Pictures in a document load side by side rather than one after another: two
  parts of the same file can be read at once now.
- A password-protected document opens read-only. Saving it wrote the content
  back out without the protection its author asked for, and said nothing.

## 4.18.0

- A spreadsheet shows ten times as many rows: the cap rises from 10,000 to
  100,000, bounded by how wide the sheet is.
- Rich text (.rtf), Apple Pages, Numbers and Keynote files, and OpenDocument
  files saved as flat XML, all open.
- Markdown files open as prose - headings, emphasis, lists, tables and links -
  rather than as their own source.
- Markdown and CSV files no longer offer to open themselves in another app. That
  offer is for a file the app shows rather than reads, and both are read.
- PowerPoint presentations render in colour, and line breaks in them are kept.
- PDFs open faster, zoom faster, and their text can be selected and searched
  where it came out garbled before.
- A document saved by the app opens in LibreOffice again.
- A document that fails to open while the app is in the background no longer
  crashes it on the way back.
- Sharing a document, or opening it in another app, no longer freezes the app
  while its copy is written. A large document could freeze it long enough for
  Android to offer to close it.
- Handing the same document on twice no longer empties the copy.

## 4.17.0

- A PDF saved straight out of a browser opens. The web server's response was
  still sitting in front of the file, so it was read as plain text and shown as
  pages of its own source, or refused as an unsupported format.
- A password-protected Word, Excel or PowerPoint file says so, instead of
  failing to open for no stated reason. No password opens one yet, so the app no
  longer asks for one either.
- A table's repeating header row is no longer dropped, in documents and
  spreadsheets alike.
- Text copied out of a PDF reads as words rather than as letters spaced apart,
  where the file draws it one glyph at a time.
- Selecting or finding text in a PDF highlights the words themselves rather than
  a trail of narrow boxes beside them.
- More of a PDF's writing shows: text the file places with nothing in between
  was dropped and now appears.
- More PDFs open at all, including files whose writing nests brackets inside it.
- Pictures in a Word or Excel document appear, instead of a broken-image mark
  where each one should be.

## 4.16.0

- Dark mode reaches the document again, not just the screen around it.
- Night mode is the app's own now, switched over the open document: reading at
  night no longer means turning the whole phone dark first.
- Whether the document itself is darkened is a switch over it too, remembered
  for documents, PDFs and images apart, so a scanned page or a photograph can
  stay as it was written while text goes dark.
- The page borders are switched over the open document as well as from the
  landing screen, and the document comes back where you were reading it.
- A large text file appears at once. A megabyte took the better part of a minute
  to lay out and now takes under a second.
- A text file of prose is read as text, not mistaken for a spreadsheet because
  its sentences contain commas. Short comma-separated values still open as one.
- Text reflowed to the screen keeps a small margin from the edge instead of
  starting at the very first pixel.
- PDFs that do not carry their own fonts read properly: the words no longer
  drift further right along each line, and Find lands on the word you looked for
  rather than the one beside it. Bold and italic writing is drawn bold and
  italic, instead of at the plain font's widths.
- A PDF line that mixes fonts or sizes sits straight: subscripts and
  superscripts land where the file puts them, and the text after a bullet stays
  with the highlight that selects it.
- Selecting or finding across words in a PDF covers the spaces between them
  rather than leaving a sliver of white in every gap.
- A filled-in PDF form shows what was filled in, and a marked-up one shows its
  notes and highlights.
- A scanned PDF shows the scan rather than a blank page.
- Justified writing in a PDF is spaced the way the file asks instead of falling
  short of the margin, and a page written sideways is turned the right way up.
- More PDFs come out right: writing set in a cut-down font shows the characters
  it should, and files whose compressed parts end short open at all.
- Tapping the text of a paged document reaches it, so selecting and copying work
  where the page used to swallow the tap.
- A Word document is spaced the way Word spaces it: the gaps above and below
  paragraphs, the height of a line, lists that stay tight, and table rows that
  keep the height they were given.
- A Word table follows the style it was built with, so its writing looks the way
  the document sets it up.

## 4.15.0

- PDFs look much closer to the original: text sits at the right place and size,
  colours match, pages are trimmed the way a PDF viewer trims them, and more of
  their images come through. Some PDFs that opened blank now open properly.
- Text is shown in the font the document asks for. Slides whose writing was
  there but invisible now show it, and spreadsheet cells are drawn in their own
  font rather than the sheet's.
- Documents built on a template keep their layout: a letter's address and date
  land in their boxes, and the page keeps the margins its letterhead needs.
- Images sit where the document puts them, centred if the file centres them, and
  stay inside their frames instead of covering the page.
- Blank lines survive being copied out of a document.
- Large or unusually built documents open instead of crashing the app, and take
  less memory while they do. A single unreadable character no longer costs you
  the whole document.

## 4.14.0

- The app opens on the documents you had open recently, instead of a welcome
  screen there was nothing to do on.
- A new look throughout, following your phone's light or dark setting, with what
  you can do to an open document moved down within reach of your thumb.
- Leaving a document with unsaved changes now asks first, instead of dropping
  them.
- Saving asks only once where to put the file.
- A .csv now opens as a real spreadsheet: the separator is worked out from the
  file, quoted fields stay whole, and a value that only looks like a number is
  left as text. It used to be listed line by line.
- Spreadsheets are drawn in a quieter grid, under a row and column ruler that
  stays put while you scroll.
- A .docx now breaks onto the pages it was written for, and the markers of a
  numbered list come along when you copy text out of one.
- A document that is not saved in UTF-8 comes out as readable text instead of
  garbled characters.
- Opening an archive lists its entries as files instead of one page of gibberish.
- Embedded fonts in a PDF no longer come out as boxes or as the wrong letters.
- svg, ico, jxl, jp2, psd, wmf and emf are recognised and shown as images.
- An .xml file opens properly laid out instead of as one long line.
- A file the app cannot open is no longer offered for upload to our conversion
  service, so no document leaves your device. This affected .rtf and WordPerfect.
- The paid app no longer carries Google's advertising code at all, and there is
  now a build with nothing proprietary in it for F-Droid.
- Turning down the consent form in the free app leaves a limited ad, which
  carries no identifiers, rather than an empty space.
- Smaller fixes to plain text, to the margin documents open with, and to the
  promotion in the free app, which varies again from one launch to the next.

## 4.13.0

- Saving is safer. A save that fails no longer leaves the original file damaged,
  and saving a document that got shorter no longer leaves the tail of the old
  file behind — which could make an .odt or .docx stop opening entirely.
- A file the app recognises but cannot open now says so directly, with a way to
  get in touch, instead of asking to upload it to the conversion service first.
  The upload offer stays for formats the app genuinely does not support, such as
  iWork, WordPerfect and DXF.
- Audio and video files handed to the app now play, and archives, plain text,
  images and fonts are shown by the engine.
- The review prompt now appears only after a document you opened yourself, or on
  the start screen, and never before the third use.

## 4.12.0

No user-facing changes. The engine is now taken from a prebuilt package, which
makes the app buildable from source without a native toolchain.

## 4.11.0

- Presentations open in the app: .pptx and .ppt, along with legacy .xls and .doc,
  are rendered by the built-in engine.
- The list of formats the app accepts now comes from the engine itself instead of
  a hand-maintained list. Templates, macro-enabled variants, flat XML flavours and
  extensions such as .dot, .pot, .pps and .xlt are recognised where they were not
  before.
- .xlsb is no longer offered, because it cannot be opened. It used to be accepted
  and then fail.
- The Edit action now appears based on what the engine says about the open
  document, rather than on its file type.
- Uploading a file the conversion service refuses now reports the failure instead
  of showing a browser error page.

## 4.10.0

- Engine update. Opening a document no longer fails when a network port is still
  held from an earlier run.

## 4.9.0

- Fixed a crash on startup that could stop the app from launching at all.
- Documents in the recently opened list can be opened again on a later launch.
  Their entries used to become unreadable as soon as the app was closed.
- Duplicates no longer pile up in the recently opened list.

## 4.8.0

No user-facing changes. Release and build process only.

## 4.7

A large engine update, replacing the two external rendering backends with the
app's own implementations.

**PDF**

- Rendered by the built-in engine. Text is placed by its baseline, embedded fonts
  (TrueType, CFF, Type1, Type3) are used where present and substituted where not,
  and non-embedded fonts fall back to standard metrics.
- Images, vector graphics, gradients, tiling patterns, clipping, transparency and
  blend modes are drawn.
- Password-protected PDFs can be opened, and damaged cross-reference tables are
  recovered rather than rejected.
- Links inside the document and to the web are clickable.
- CJK text in older documents displays correctly.
- Long documents are rendered page by page.

**Word, Excel and PowerPoint**

- The legacy .doc, .xls and .ppt formats are read by the built-in engine.
  Character formatting, cell fonts and fills, pictures, slide sizes and slide
  names are carried over.
- .pptx slide dimensions and tables, .xlsx merged cells and cell value types, and
  .docx merged table cells are handled.

**OpenDocument**

- Subscript and superscript, percentage line height and first-line indent are
  applied.

**App**

- PDFs and images open fitted to the screen width on phones.
- The app no longer offers itself for unrelated content such as contact cards. A
  switch on the start screen restores the previous behaviour.
- Pressing back in a document you opened from inside the app returns to the start
  screen instead of closing the app. Documents opened from another app still
  return to that app.
- Page tabs are shown only for spreadsheets, one per sheet. Every other format
  shows the whole document.
- The suggestion to upload the file no longer appears after a document has
  loaded successfully.
- Fixed a crash when uploading a file on Android 6 and 7.
- File type detection falls back to the file extension when the system reports an
  unknown type.

## 4.6

No user-facing changes. Build and engine maintenance.
