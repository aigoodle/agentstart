package io.aigoodle.channel.email;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class EmailChannelTest {
    @Test
    void netEaseNeedsOnlyAddressAndAuthorizationCode() {
        var config = config(null, null, null, null, null, null);
        assertEquals("smtp.163.com", config.smtpHost());
        assertEquals("imap.163.com", config.imapHost());
        assertEquals("test@163.com", config.from());
        assertTrue(config.ssl());
        assertFalse(config.startTls());
        assertEquals(
                List.of("username", "password"),
                new EmailChannel().credentialSchema().get("required"));
    }

    @Test
    void preservesExplicitServerAndTransportSettings() {
        var config = config("smtp.example.com", "imap.example.com", "alias@example.com", false, null, 15);
        assertEquals("smtp.example.com", config.smtpHost());
        assertEquals("imap.example.com", config.imapHost());
        assertEquals("alias@example.com", config.from());
        assertFalse(config.ssl());
        assertTrue(config.startTls());
    }

    @Test
    void rejectsInvalidPollingAndPortsBeforeConnecting() {
        assertThrows(IllegalArgumentException.class, () -> config(null, null, null, null, null, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new EmailChannel.Config(
                        "localhost", 0, "localhost", 993, "test@163.com", "code", null, true, false, 30, "test"));
    }

    @Test
    void readsPlainTextWithoutAttachmentOrHtmlNoise() throws Exception {
        var mail = new MimeMessage(Session.getInstance(new Properties()));
        var mixed = new MimeMultipart("mixed");
        var attachment = new MimeBodyPart();
        attachment.setText("private attachment");
        attachment.setDisposition(Part.ATTACHMENT);
        mixed.addBodyPart(attachment);
        var text = new MimeBodyPart();
        text.setText("邮件正文", "UTF-8");
        mixed.addBodyPart(text);
        mail.setContent(mixed);
        mail.saveChanges();
        assertEquals("邮件正文", EmailChannel.body(mail));
    }

    private static EmailChannel.Config config(
            String smtp, String imap, String from, Boolean ssl, Boolean tls, Integer interval) {
        return new EmailChannel.Config(
                smtp, null, imap, null, "test@163.com", "code", from, ssl, tls, interval, "test");
    }
}
