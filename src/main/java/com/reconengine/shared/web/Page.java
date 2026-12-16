package com.reconengine.shared.web;

import java.util.List;

/**
 * A page of results with an opaque keyset cursor. Keyset pagination ({@code WHERE id > :cursor}) costs the
 * same on page 1 and page 10,000, unlike OFFSET which reads and discards every skipped row.
 */
public record Page<T>(List<T> items, String nextCursor) {}
