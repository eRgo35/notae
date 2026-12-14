%% Writes every line of a score as a page of its own: line-1.pdf, line-2.pdf and so on. The pages
%% have one width and a margin, so that nothing is cut off and a viewer can stack them. The lines
%% are `notae-width` millimetres wide, defined after this file, and break where LilyPond chooses:
%% the source's own breaks are for its paper.
\version "2.24.0"
\include "lilypond-book-preamble.ly"

#(define notae-cairo (resolve-module '(lily framework-cairo)))
#(define notae-write (module-ref notae-cairo 'output-stencil))
break = {}
#(define notae-lines '())
#(define notae-count 0)

%% LilyPond calls this for each line; keep it until the width of them all is known.
#(module-define! notae-cairo 'output-stencil
  (lambda (basename stencil paper formats)
    ;; The space between two pieces is a line too, with nothing in it.
    (if (not (inf? (cdr (ly:stencil-extent stencil X))))
        (set! notae-lines (append notae-lines (list (list stencil paper formats)))))))

#(define (notae-write-line line left right)
  (let* ((stencil (car line))
         (paper (cadr line))
         (mm (ly:output-def-lookup paper 'mm))
         (height (ly:stencil-extent stencil Y)))
    (set! notae-count (1+ notae-count))
    (notae-write
      (format #f "line-~a" notae-count)
      (ly:make-stencil
        (ly:stencil-expr stencil)
        (cons (- left (* 3.5 mm)) (+ right (* 3.5 mm)))
        (cons (- (car height) (* 2 mm)) (+ (cdr height) (* 2 mm))))
      paper
      (caddr line))))

#(define (toplevel-book-handler book)
  (let* ((paper (ly:book-paper book))
         (mm (ly:output-def-lookup paper 'mm)))
    ;; The paper fits the line, or LilyPond takes the line from the paper's margins.
    (ly:output-def-set-variable! paper 'paper-width (* (+ notae-width 20) mm))
    (ly:output-def-set-variable! paper 'left-margin (* 10 mm))
    (ly:output-def-set-variable! paper 'right-margin (* 10 mm))
    (ly:output-def-set-variable! paper 'line-width (* notae-width mm))
    (ly:output-def-set-variable! paper 'indent 0))
  (set! notae-lines '())
  (print-book-with-defaults-as-systems book)
  (let ((widths (map (lambda (line) (ly:stencil-extent (car line) X)) notae-lines)))
    (for-each
      (lambda (line)
        (notae-write-line line
          (apply min (map car widths))
          (apply max (map cdr widths))))
      notae-lines)))

#(define default-toplevel-book-handler toplevel-book-handler)
