- Reading an existing String or Integer key of a `Map` with `map[key]`,
  `containsKey` or `atIfAbsent` takes less time. The behavior does not change,
  and keys with their own `hash` or `==` are still asked for them.
