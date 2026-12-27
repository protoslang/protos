- Large `while` loops no longer lose their compiled code while they run. Truffle
  could reject the compiled loop and compile it again, which added about 3
  seconds to many parses of a 10 MB JSON text. The interpreter now clears
  the unused operand slots at the end of each iteration of a large loop. Small
  loops do not change. This is a workaround until
  [oracle/graal#15456](https://github.com/oracle/graal/issues/15456) is resolved.
