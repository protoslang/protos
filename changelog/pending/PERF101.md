- The first SHA-256 digests of a process take less time with `std:crypto/sha256`.
  On Native, the first digest of 64 KB takes about 74 ms instead of 92 ms, and
  the first one of 424 KB about 129 ms instead of 180 ms. The digests do not
  change.
