package com.ft.forma.service;

/**
 * Sends plain-text email. The single email entry point of the backend: features that need to mail a user (email
 * verification today) call this and never talk to a mail library themselves.
 */
public interface EmailService {

    /** @throws EmailDeliveryException when the message could not be handed to the provider. */
    void send(String to, String subject, String textBody);
}
