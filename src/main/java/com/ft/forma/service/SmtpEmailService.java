package com.ft.forma.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * {@link EmailService} over SMTP (Spring's JavaMailSender, configured by spring.mail.* / MAIL_* variables).
 * Not configured or refused = {@link EmailDeliveryException}. The body is never logged: it can contain a code.
 */
@Service
public class SmtpEmailService implements EmailService {

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String from;

    public SmtpEmailService(ObjectProvider<JavaMailSender> mailSender, @Value("${email.from:}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public void send(String to, String subject, String textBody) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null || from == null || from.isBlank()) {
            throw new EmailDeliveryException("Email delivery is not configured.", null);
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(textBody);
            sender.send(message);
        } catch (MailException ex) {
            throw new EmailDeliveryException("The email could not be delivered.", ex);
        }
    }
}
