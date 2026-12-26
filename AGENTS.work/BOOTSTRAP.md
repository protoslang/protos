# Frontend seed

The lexer and parser are written in Protos (`protos/lib/source`), and they are
the only ones. The build therefore needs sources that something already
recognized: `scripts/build/frontend-seed.bin`. It holds the text and the
Surface tree of every library source at the time it was written. Only the
build reads it; it is not part of the JAR or the Native executable.

`scripts/build/prepare-code.xml` runs after compilation. A source whose exact
text is in the seed uses the stored tree. Any other source is recognized by the
frontend that the seed itself contains, run by the classes just compiled. The
step prints how many sources were not in the seed.

## Ordinary changes

Edit library sources, including Core and the parser, without touching the seed.
A clean build only takes longer as more sources differ from it.

## When to regenerate it

- The library uses syntax that the parser in the seed does not know.
- The Core or the parser in the seed no longer runs on the current runtime, for
  example after a facility they use is renamed or removed.
- `ProtosPreparedCodeTest` reports that a source has another tree in the seed,
  because the parser or the Surface records changed. While the parser sources
  differ from the seed, that test recognizes the whole library and takes about
  20 seconds; with a current seed it reads only Core and the parser.
- Many sources differ from it and clean builds are noticeably slower.

`make frontend-seed` rewrites the file with the packaged Protos in `target/`.
Commit it together with the change that needs it. Never edit it by hand, and do
not regenerate it in unrelated changes: every version stays in the history.

## When the current build cannot run

Use a build that still works, for example a clone at the previous commit:

- `make frontend-seed FRONTEND_SEED_JAR=<its protos-*.jar>` recognizes the
  current library with that build. The records must have the same shape in both.
  The trees are those of its parser: build, and run `make frontend-seed` again
  without the variable.
- For new syntax, first teach the parser the syntax using only the old one,
  build, regenerate the seed, and only then use the syntax in the library.
- For a changed runtime facility, keep the old and the new one together, move
  the library to the new one, regenerate the seed, and then remove the old one.
- For changed Surface records, add the new form, move the parser to it,
  regenerate the seed, and then remove the old form.
