# Strict Base64 Standard Library contract (D323-B)

Status: Normative. Language version: 0.1. Decision: D323-B. Implementation: I234.

## Ownership and module surface

`std:text/base64` is a normal, independently importable Standard Library MODULE. It is not part of Core, Prelude or a generalized Base64 framework. Its public module object has exactly two own operations:

- `encode(bytes: Bytes) -> String`
- `decode(text: String) -> Bytes`

Except for the alphabet and the padding defined here, both operations follow the contract of `std:text/base64url` in [`BASE64URL.md`](BASE64URL.md): input admission, synchronous execution without authority or effects on the input, exact octets, fresh results, errors and resource behavior.

## Encoding

`encode` uses the RFC 4648 section 4 alphabet `ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/`. Three octets produce four characters. One remaining octet produces two characters and `==`; two remaining octets produce three characters and `=`. The number of characters is therefore always a multiple of four. The encoder never emits line breaks or separators. Encoding empty Bytes returns `""`.

## Strict decoding and canonicality

`decode` accepts exactly the Strings that `encode` can return. Each of the following signals an Error:

- a character outside the alphabet, including `-`, `_`, whitespace, line breaks and non-ASCII characters;
- missing, extra or misplaced `=` padding; and
- nonzero unused low bits in the last character before the padding.

Thus `Zg==` and `Zm8=` are valid, while `Zg`, `Zh==` and `Zm9=` are invalid.
