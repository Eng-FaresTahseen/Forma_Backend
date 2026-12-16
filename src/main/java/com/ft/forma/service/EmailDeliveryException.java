package com.ft.forma.service;

/** An email could not be handed to the mail provider (not configured, refused, timeout). Never carries message content. */
public class EmailDeliveryException extends RuntimeException {
    public EmailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
