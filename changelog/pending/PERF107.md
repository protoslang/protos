- Reduce the time of the first parse with `std:source/parser` in a process: on
  Native, 10 sources with 97,513 characters take about 20% less, and about 35%
  less after several rounds. The lexer makes fewer calls for each piece and the
  parser prepares its tokens in one pass. Pieces, trees, positions, errors and
  limits do not change (PERF107).
