# Drawing on lines, and All pages line by line

Asked for on 2026-12-30: line by line, All pages shows only the chant of a score with both notations; and drawing,
highlighting and text should work there as on the pages, in one long strip without the gaps and swaps of pages.

**All pages** shows every version's drawing, one after another, as one strip. A version without a drawing (a scan) adds
nothing to it and is shown by choosing it. A score with fewer than two valid versions shows the first drawing, as before.

**Draw** keeps the lines on screen. It goes to the PDF only while the lines are still opening.

**Where marks are kept.** In the same overlay as the marks on pages. Each line has a page number of its own:
`200 000 000` for chant or `400 000 000` for modern, plus `100 000` × the drawing's width in millimetres, plus the line.
The core gives each drawing's first number (`LineFile.first_page`, `overlays::line_pages`). An older Notae sees them as
pages its PDF does not have: it does not show them, and keeps them. No library has to be built again.

**Width.** Lines break in other places at another width, so a mark belongs to the lines of one width. A score with marks
on lines is shown at that width on every screen, scaled to fit. On a phone, lines drawn on at a tablet's width are
therefore small; a pinch enlarges them.

**Over several lines.** A mark is kept with the line it starts on and may run up to six lines up or down. The eraser takes
the marks that reach the line it is on.

**PDF marks** are not shown on lines, so a score with marks on its PDF alone still opens as its PDF, and says so. In a set
its pages are shown in the column without their blank ends, as far as the marks reach.

**Not done:** marks that move with the bars to another width. That needs the place of the staff on each line, and the bars
of chant, in the library (`notae build`), and every library built again.
