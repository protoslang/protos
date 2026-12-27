- PERF096: Indexed reads, indexed writes and `size()` answer their result
  directly to the expression that uses it instead of passing it through a
  temporary local. Numbers read from an Array of Integers or Floats reach
  arithmetic and comparisons without being boxed. No observable behavior
  changes.
