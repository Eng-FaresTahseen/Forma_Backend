package com.ft.forma.logic;

/** An uploaded image failed validation. The message is safe to show to the user. */
public class ImageRejectedException extends RuntimeException {
    public ImageRejectedException(String message) { super(message); }
}
