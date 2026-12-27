- PERF096: Array literals and `Array(...)` calls answer the new Array directly
  to the expression that uses it instead of passing it through a temporary
  local, and values read from or written to an Array are no longer checked
  again by every use. No observable behavior changes.
