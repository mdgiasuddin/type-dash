package com.typedash.room;

/**
 * A user-facing problem (room full, race already started, not the host...).
 */
public class RaceException extends RuntimeException {
    public RaceException(String message) {
        super(message);
    }
}
