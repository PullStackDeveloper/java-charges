package com.taller.charges;

/** Thrown when a monetary amount or currency is invalid (BUG-4). Maps to HTTP 400. */
public class InvalidMoneyException extends RuntimeException {
    public InvalidMoneyException(String message) {
        super(message);
    }
}
