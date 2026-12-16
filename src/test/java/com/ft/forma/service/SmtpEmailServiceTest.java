package com.ft.forma.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** The one place that talks to the mail library: every problem becomes an EmailDeliveryException. */
class SmtpEmailServiceTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
    private final JavaMailSender sender = mock(JavaMailSender.class);

    @Test
    void sendsAPlainTextMessageFromTheConfiguredSender() {
        when(provider.getIfAvailable()).thenReturn(sender);

        new SmtpEmailService(provider, "no-reply@example.com").send("sam@example.com", "Subject", "Body 123456");

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertEquals("no-reply@example.com", sent.getValue().getFrom());
        assertArrayEquals(new String[]{"sam@example.com"}, sent.getValue().getTo());
        assertEquals("Subject", sent.getValue().getSubject());
        assertEquals("Body 123456", sent.getValue().getText());
    }

    @Test
    void notConfiguredIsADeliveryFailure() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertThrows(EmailDeliveryException.class,
                () -> new SmtpEmailService(provider, "no-reply@example.com").send("a@example.com", "s", "b"));

        when(provider.getIfAvailable()).thenReturn(sender);
        assertThrows(EmailDeliveryException.class,
                () -> new SmtpEmailService(provider, " ").send("a@example.com", "s", "b"));
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void providerErrorsBecomeADeliveryFailureWithoutLeakingTheBody() {
        when(provider.getIfAvailable()).thenReturn(sender);
        doThrow(new MailSendException("smtp refused")).when(sender).send(any(SimpleMailMessage.class));

        EmailDeliveryException ex = assertThrows(EmailDeliveryException.class,
                () -> new SmtpEmailService(provider, "no-reply@example.com").send("a@example.com", "s", "secret 123456"));

        assertFalse(String.valueOf(ex.getMessage()).contains("123456"));
    }
}
