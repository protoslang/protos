- Assignments to module variables use a cached property write instead of a
  general lookup outside compiled code. In a loop at the top level of a file,
  this nearly halves the time in the Native interpreter.
