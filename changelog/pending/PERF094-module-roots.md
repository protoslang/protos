- Source modules are entered with the same argument header as functions, so
  the first compilation of a loop at the top level of a file is no longer
  discarded.
- Compiled code that reads or assigns module variables no longer includes the
  general lookup for a missing variable until a program needs it.
