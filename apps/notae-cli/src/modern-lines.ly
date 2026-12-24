%% Writes every line of a score as a page of its own in lines.pdf, the size of each page in
%% line-sizes, and the bars on each page in line-bars. The pages have one width and a margin, so that nothing is cut off and a viewer can
%% stack them. They are in one file so that they share their fonts. The lines
%% are `notae-width` millimetres wide, defined after this file, and break where LilyPond chooses:
%% the source's own breaks are for its paper.
\version "2.24.0"
\include "lilypond-book-preamble.ly"

#(define notae-cairo (resolve-module '(lily framework-cairo)))
#(define notae-write (module-ref notae-cairo 'output-stencils))
#(define notae-lily (resolve-module '(lily)))
break = {}

%% A source that keeps its own breaks forbids all others, with `\autoLineBreaksOff` or
%% `line-break-permission = ##f`: its lines may break at every bar line again. `\noBreak` stays.
#(define (notae-break-at-bars context)
  (let ((bar #f))
    (make-engraver
      (acknowledgers
        ((bar-line-interface engraver grob source-engraver) (set! bar #t)))
      ((stop-translation-timestep engraver)
        (let ((column (ly:context-property context 'currentCommandColumn)))
          (if (and bar
                   (ly:grob? column)
                   (not (ly:grob-property column 'line-break-permission)))
              (ly:grob-set-property! column 'line-break-permission 'allow)))
        (set! bar #f)))))

\layout { \context { \Score \consists #notae-break-at-bars } }

%% Each line: its stencil, paper and formats, and whether it is words (a title or a markup).
#(define notae-lines '())
%% The pages of all books so far, in order: each a stencil and the scale it is measured in.
#(define notae-pages '())
%% Whether each line LilyPond is about to write is words, in order.
#(define notae-words '())
%% The bars of each line LilyPond is about to write, in order, as `notae-system-bars` gives them.
#(define notae-bars '())

%% The bars of a line: for each, LilyPond's number of it and where it starts and ends, from the
%% line's start to its end, in the line's units; none for words. A bar starts at a column at the
%% start of a measure, and the line's first bar where the line starts.
#(define (notae-system-bars system)
  (let ((grob (ly:prob-property system 'system-grob #f)))
    (if (not (ly:grob? grob))
        '()
        (let* ((location (lambda (column) (ly:grob-property column 'rhythmic-location #f)))
               (columns (filter (lambda (column)
                                  (and (ly:grob-property column 'non-musical #f)
                                       (pair? (location column))))
                                (ly:grob-array->list (ly:grob-object grob 'columns))))
               (at (lambda (column) (ly:grob-relative-coordinate column grob X)))
               (starts-measure (lambda (column)
                                 (zero? (ly:moment-main (cdr (location column)))))))
          (if (< (length columns) 2)
              '()
              (let* ((first (car columns))
                     (end (car (last-pair columns)))
                     (inner (filter (lambda (column)
                                      (and (not (eq? column first))
                                           (not (eq? column end))
                                           (starts-measure column)))
                                    columns)))
                (let loop ((points (append (list first) inner (list end))) (bars '()))
                  (if (null? (cdr points))
                      (reverse bars)
                      (loop (cdr points)
                            (cons (list (car (location (car points)))
                                        (at (car points))
                                        (at (cadr points)))
                                  bars))))))))))

%% LilyPond gives every line the left end of the one that reaches furthest left, so that words
%% that stick out to the left of the music move every line; here each keeps its own.
#(module-define! notae-lily 'generate-system-stencils
  (lambda (paper-book)
    (let ((systems (ly:paper-book-systems paper-book)))
      (set! notae-words (map (lambda (system) (ly:prob-property system 'is-title #f)) systems))
      (set! notae-bars (map notae-system-bars systems))
      (map (lambda (system)
             (let ((stencil ((module-ref notae-lily 'paper-system-stencil) system)))
               ;; An empty one, the space between two pieces, is left out later.
               (if (ly:stencil-empty? stencil X)
                   stencil
                   (ly:make-stencil
                     (ly:stencil-expr stencil)
                     (ly:stencil-extent stencil X)
                     ((module-ref notae-lily 'stencil-valid-extent) stencil Y)))))
           systems))))

%% LilyPond calls this for each line; keep it until the width of them all is known.
#(module-define! notae-cairo 'output-stencil
  (lambda (basename stencil paper formats)
    (let ((words (and (pair? notae-words) (car notae-words)))
          (bars (if (pair? notae-bars) (car notae-bars) '())))
      (if (pair? notae-words) (set! notae-words (cdr notae-words)))
      (if (pair? notae-bars) (set! notae-bars (cdr notae-bars)))
      ;; The space between two pieces is a line too, with nothing in it.
      (if (not (inf? (cdr (ly:stencil-extent stencil X))))
          (set! notae-lines (append notae-lines (list (list stencil paper formats words bars))))))))

#(define (notae-extent line) (ly:stencil-extent (car line) X))
#(define (notae-left lines) (apply min (map (lambda (line) (car (notae-extent line))) lines)))
#(define (notae-right lines) (apply max (map (lambda (line) (cdr (notae-extent line))) lines)))

%% The page of a line: from `left` to `right`, with a margin of 3.5 mm all round. A line that does
%% not fit, such as words that do not wrap or a bar too wide, is made smaller until it does, from
%% the side it starts at. The lines are measured in units of `scale` millimetres. Returns the page,
%% the scale and the line's bars, moved as the line is and measured from the page's left edge.
#(define (notae-page line left right scale)
  (let* ((stencil (car line))
         (margin (/ 3.5 scale))
         (from (car (notae-extent line)))
         (to (cdr (notae-extent line)))
         (smaller (min 1 (/ (- right left) (- to from))))
         (fixed (cond ((>= from left) left)
                      ((<= to right) right)
                      (else (/ (+ left right) 2))))
         (fits (and (>= from (- left 0.01)) (<= to (+ right 0.01))))
         (fitted (if fits
                     stencil
                     (ly:stencil-translate-axis
                       (ly:stencil-scale stencil smaller smaller)
                       (* fixed (- 1 smaller))
                       X)))
         ;; A line as wide as the page that starts elsewhere moves into it.
         (shift (let ((extent (ly:stencil-extent fitted X)))
                  (cond ((< (car extent) left) (- left (car extent)))
                        ((> (cdr extent) right) (- right (cdr extent)))
                        (else 0))))
         (fitted (ly:stencil-translate-axis fitted shift X))
         (moved (lambda (x)
                  (- (+ (if fits x (+ (* x smaller) (* fixed (- 1 smaller)))) shift)
                     (- left margin))))
         (height (ly:stencil-extent fitted Y)))
    (list
      (ly:make-stencil
        (ly:stencil-expr fitted)
        (cons (- left margin) (+ right margin))
        (cons (- (car height) margin) (+ (cdr height) margin)))
      scale
      (map (lambda (bar) (list (car bar) (moved (cadr bar)) (moved (caddr bar))))
           (list-ref line 4)))))

%% Writes the pages of all books so far. LilyPond gives the pages of a file one size, so all are as
%% large as the largest, with the line in the bottom left corner; line-sizes has the width and the
%% height, in whole points, that each page is cut to, and line-bars each page's bars: a number and
%% where the bar starts and ends, in points from the page's left edge.
#(define (notae-write-pages paper scale)
  (let* ((point (/ 25.4 72 scale))
         ;; A source may have books of different staff sizes.
         (pages (map (lambda (page)
                       (let ((factor (/ (cadr page) scale)))
                         (ly:stencil-scale (car page) factor factor)))
                     notae-pages))
         (size (lambda (page axis)
                 (inexact->exact
                   (ceiling (- (/ (interval-length (ly:stencil-extent page axis)) point) 0.01)))))
         (largest (lambda (axis) (* point (apply max (map (lambda (page) (size page axis)) pages)))))
         (width (largest X))
         (height (largest Y)))
    (notae-write
      "lines"
      (map (lambda (page)
             (let ((x (car (ly:stencil-extent page X)))
                   (y (car (ly:stencil-extent page Y))))
               (ly:make-stencil
                 (ly:stencil-expr (ly:stencil-translate page (cons (- x) (- y))))
                 (cons 0 width)
                 (cons 0 height))))
           pages)
      '()
      paper
      '("pdf"))
    (call-with-output-file "line-sizes"
      (lambda (port)
        (for-each (lambda (page) (format port "~a ~a\n" (size page X) (size page Y))) pages)))
    (call-with-output-file "line-bars"
      (lambda (port)
        (for-each
          (lambda (page)
            (let ((points (lambda (x) (/ (* x (/ (cadr page) scale)) point))))
              (for-each
                (lambda (bar)
                  (format port "~a ~,3f ~,3f " (car bar) (points (cadr bar)) (points (caddr bar))))
                (caddr page))
              (newline port)))
          notae-pages)))))

%% Lays the book out with lines `line-width` millimetres wide, and returns how many millimetres
%% wide the music is with all that sticks out of it, such as the names of the voices on the left.
#(define (notae-lay-out book line-width scale)
  ;; A `\bookpart` can have a paper of its own; since LilyPond 2.27 one without it gives #f.
  (for-each
    (lambda (paper)
      ;; The paper fits the line, or LilyPond takes the line from the paper's margins.
      (ly:output-def-set-variable! paper 'paper-width (+ line-width 20))
      (ly:output-def-set-variable! paper 'left-margin 10)
      (ly:output-def-set-variable! paper 'right-margin 10)
      (ly:output-def-set-variable! paper 'line-width line-width)
      (ly:output-def-set-variable! paper 'indent 0))
    (filter ly:output-def? (cons (ly:book-paper book) (map ly:book-paper (ly:book-book-parts book)))))
  (set! notae-lines '())
  (print-book-with-defaults-as-systems book)
  (let ((music (filter (lambda (line) (not (cadddr line))) notae-lines)))
    (if (null? music) 0 (* scale (- (notae-right music) (notae-left music))))))

%% What sticks out of the music goes inside the width: the lines get narrower by it, a few times
%% at most, as they then break elsewhere, and the narrowest music is kept.
#(define (toplevel-book-handler book)
  (let ((scale (ly:output-def-lookup (ly:book-paper book) 'output-scale)))
    (let loop ((line-width notae-width) (tries 3) (best #f))
      (let* ((wide (notae-lay-out book line-width scale))
             (best (if (and best (<= (car best) wide)) best (cons wide notae-lines))))
        (if (and (eq? (cdr best) notae-lines)
                 (> wide (+ notae-width 0.5))
                 (> tries 0)
                 (> line-width (/ notae-width 2)))
            (loop (max (/ notae-width 2) (- line-width (- wide notae-width))) (1- tries) best)
            (set! notae-lines (cdr best)))))
    ;; The page is as wide as the lines, or as the width when they are wider: then it starts
    ;; where the lines that fit it start.
    (if (pair? notae-lines)
        (let* ((width (/ notae-width scale))
               (fit (filter (lambda (line) (<= (interval-length (notae-extent line)) width))
                            notae-lines))
               (wide (> (- (notae-right notae-lines) (notae-left notae-lines)) (+ width 0.01)))
               (left (cond ((not wide) (notae-left notae-lines))
                           ((pair? fit) (notae-left fit))
                           (else 0)))
               (right (if wide (+ left width) (notae-right notae-lines))))
          (set! notae-pages
            (append notae-pages
              (map (lambda (line) (notae-page line left right scale)) notae-lines)))
          (notae-write-pages (cadr (car notae-lines)) scale)))))

#(define default-toplevel-book-handler toplevel-book-handler)
