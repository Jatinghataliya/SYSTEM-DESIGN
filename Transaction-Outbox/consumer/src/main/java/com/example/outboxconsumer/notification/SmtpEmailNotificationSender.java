package com.example.outboxconsumer.notification;

import com.example.outboxconsumer.application.EventNotificationSender;
import com.example.outboxconsumer.application.OrderCreatedEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
public class SmtpEmailNotificationSender implements EventNotificationSender {
    private final JavaMailSender mailSender;
    private final String recipient;
    private final String from;

    public SmtpEmailNotificationSender(JavaMailSender mailSender,
                                       @Value("${app.notification.recipient}") String recipient,
                                       @Value("${app.notification.from}") String from) {
        this.mailSender = mailSender;
        this.recipient = recipient;
        this.from = from;
    }

    @Override
    public void send(OrderCreatedEvent event) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject("Order " + event.payload().orderId() + " created");
        message.setText("""
                Your order has been created.

                Order ID: %s
                Status: %s
                Total: %s
                """.formatted(
                event.payload().orderId(),
                event.payload().status(),
                event.payload().totalAmount()
        ));
        mailSender.send(message);
    }
}
