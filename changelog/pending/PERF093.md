- `protos test` on the JVM now compiles the Java code of the runtime with C2.
  Truffle still compiles Protos code with Graal. Before, Graal recompiled the
  bytecode interpreter again and again during a test run, which left it
  interpreted much of the time. On 4 CPUs, the longest shard of the library
  tests went from 158 to 74 seconds, one shard of the Core tests from 32 to 18
  seconds, and a small package project from 3.0 to 2.6 seconds. Timings measured
  inside `protos test` are not comparable with earlier ones. Other commands and
  the Native executable are unchanged.
