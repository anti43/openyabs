/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.mail;

import com.sun.mail.smtp.SMTPSSLTransport;

import java.io.File;
import java.io.UnsupportedEncodingException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.activation.DataHandler;
import javax.activation.DataSource;
import javax.activation.FileDataSource;
import javax.mail.Authenticator;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Multipart;
import javax.mail.NoSuchProviderException;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.internet.MimeUtility;

import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.export.Export;
import mpv5.utils.jobs.Waiter;

/**
 * A simple mail implementation, taken from
 * http://www.tutorials.de/forum/java/255387-email-mit-javamail-versenden.html
 */
public class SimpleMail implements Waiter {

    private String smtpHost = "";
    private String smtpPort = "";
    private String username = "";
    private String password = "";
    private String senderAddress = "";
    private String recipientsAddress = "";
    private String subject = "";
    private String text = "";
    private String bccAddress = null;
    private List<String> cc = new ArrayList<String>();
    private List<String> bcc = new ArrayList<String>();
    private List<String> rec = new ArrayList<String>();
    private boolean useTls;
    private boolean useSSL;
    private boolean useSmtps;
    private final List<File> attachments = new ArrayList<File>();
    private String ccAddress;
    private String senderName;
    private List<String> log = null;
    private volatile boolean sent;

    /**
     * @param smtpHost
     * @param smtpPort
     * @param username
     * @param password
     * @param useTls
     * @param useSSL
     * @param useSmtps
     * @param senderAddress
     * @param recipientsAddress
     * @param subject
     * @param text
     * @throws MessagingException
     */
    public SimpleMail(String smtpHost, String smtpPort, String username, String password, boolean useTls, boolean useSSL, boolean useSmtps, String senderAddress, String recipientsAddress, String subject, String text) throws MessagingException {
        this.smtpHost = smtpHost;
        this.smtpPort = smtpPort;
        this.username = username;
        this.password = password;
        this.useTls = useTls;
        this.useSSL = useSSL;
        this.useSmtps = useSmtps;
        this.senderAddress = senderAddress;
        this.recipientsAddress = recipientsAddress;
        split(recipientsAddress, rec);
        this.subject = subject;
        this.text = text;
        this.doSendEmail();
    }

    public SimpleMail() {
    }

    public SimpleMail(List<String> log) {
        this.log = log;
    }

    /**
     * @return true if the last attempt handed the mail over to the mail server
     */
    public boolean isSent() {
        return sent;
    }

    /**
     * @throws MessagingException
     * @author Sateesh Rudrangi
     */
    private void sendMailAsync() {
        Runnable runnable = new Runnable() {

            @Override
            public void run() {
                doSendEmail();
            }

        };
        new Thread(runnable).start();
    }

    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");
    private void doSendEmail() {
        sent = false;
        if (!useSmtps) {
            try {
                sendSmptmail();
            } catch (MessagingException ex) {
                Notificator.raiseNotification(new RuntimeException("SMTP From: " + senderAddress + " to: " + recipientsAddress, ex), log == null);
            }
        } else {
            try {
                sendSmptsMail();
            } catch (Exception ex) {
                Notificator.raiseNotification(new RuntimeException("SMTPS From: " + senderAddress + " to: " + recipientsAddress, ex), log == null);
            }
        }
    }

    @Override
    public void set(Object object, Exception exception) throws Exception {
        if (exception != null) {
            //e.g. the e-invoice is invalid: tell the user instead of only logging it
            Log.Debug(this, exception);
            String text = Messages.MAIL_NOT_SENT + " (" + recipientsAddress + "): " + exception.getLocalizedMessage();
            if (log != null) {
                log.add(text + "\n");
            } else {
                Popup.warn(text);
            }
            return;
        }
        if (exception == null) {
            try {
                if (object instanceof MailAttachments) {
                    setAttachments(((MailAttachments) object).getAttachments());
                    doSendEmail();
                } else if (object instanceof Export) {
                    setAttachment(((Export) object).getTargetFile());
                    doSendEmail();
                } else {
                    setAttachment((File) object);
                    doSendEmail();
                }
            } catch (Exception e) {
                throw e;
            }
        } else {
            throw exception;
        }
    }

    /**
     * Set the configuration for mails
     *
     * @param c
     * @throws UnsupportedOperationException
     */
    public void setMailConfiguration(MailConfiguration c) throws UnsupportedOperationException {
        if (c != null) {
            setPassword(c.getPassword());
            setSenderAddress(c.getSenderAddress());
            setSmtpHost(c.getSmtpHost());
            setSmtpPort(c.getSmtpPort());
            setUsername(c.getUsername());
            setUseTls(c.isUseTls());
            setUseSSL(c.isUseSSL());
            setUseSmtps(c.isUseSmtps());
        } else {
            throw new UnsupportedOperationException("MailConfig cannot be null!");
        }
    }

    /**
     * @return the smtpHost
     */
    public String getSmtpHost() {
        return smtpHost;
    }

    /**
     * @param smtpHost the smtpHost to set
     */
    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    /**
     * @return the smtpHost
     */
    public String getSmtpPort() {
        return smtpPort;
    }

    /**
     * @param smtpPort
     */
    public void setSmtpPort(String smtpPort) {
        this.smtpPort = smtpPort;
    }

    /**
     * @return the username
     */
    public String getUsername() {
        return username;
    }

    /**
     * @param username the username to set
     */
    public void setUsername(String username) {
        this.username = username;
    }

    /**
     * @return the password
     */
    public String getPassword() {
        return password;
    }

    /**
     * @param password the password to set
     */
    public void setPassword(String password) {
        this.password = password;
    }

    /**
     * @return the senderAddress
     */
    public String getSenderAddress() {
        return senderAddress;
    }

    /**
     * @param senderAddress the senderAddress to set
     */
    public void setSenderAddress(String senderAddress) {
        this.senderAddress = senderAddress;
    }

    /**
     * @return the recipientsAddress
     */
    public String getRecipientsAddress() {
        return recipientsAddress;
    }

    /**
     * @param recipientsAddress the recipientsAddress to set
     */
    public void setRecipientsAddress(String recipientsAddress) {
        this.recipientsAddress = recipientsAddress;
        split(recipientsAddress, rec);
    }

    /**
     * Add the addresses of a ";" separated list (trimmed, without empty and
     * duplicate entries)
     */
    private static void split(String addresses, List<String> to) {
        if (addresses == null) {
            return;
        }
        for (String a : addresses.split(";")) {
            String t = a.trim();
            if (!t.isEmpty() && !to.contains(t)) {
                to.add(t);
            }
        }
    }

    /**
     * The progress bar of the main window, if there is one
     */
    private static void progress(boolean running) {
        javax.swing.JProgressBar bar = mpv5.YabsViewProxy.instance().getProgressbar();
        if (bar != null) {
            mpv5.ui.modern.Edt.setIndeterminate(bar, running);
        }
    }

    /**
     * @return the subject
     */
    public String getSubject() {
        return subject;
    }

    /**
     * @param subject the subject to set
     */
    public void setSubject(String subject) {
        this.subject = subject;
    }

    /**
     * @return the text
     */
    public String getText() {
        return text;
    }

    private static final java.util.regex.Pattern HTML = java.util.regex.Pattern.compile(
            "(?is)<\\s*(!doctype|html|head|body|p|br|div|span|table|tr|td|th|b|i|u|strong|em|a|ul|ol|li|h[1-6]|font|img|hr|blockquote|pre|center|style)\\b[^>]*>");

    /**
     * @param text a mail text
     * @return true if it is HTML (has HTML tags), false for plain text
     */
    public static boolean isHtml(String text) {
        return text != null && HTML.matcher(text).find();
    }

    /**
     * @param text
     * @return the content type to send the text with: HTML stays HTML, plain
     * text is sent as plain text (keeps its line breaks)
     */
    public static String contentType(String text) {
        return isHtml(text) ? "text/html; charset=utf-8" : "text/plain; charset=utf-8";
    }

    /**
     * @param text the text to set
     */
    public void setText(String text) {
        this.text = text;
    }

    /**
     * @return the (first) attachment, null if none
     */
    public File getAttachment() {
        return attachments.isEmpty() ? null : attachments.get(0);
    }

    /**
     * @param attachment the only attachment, null for none
     */
    public void setAttachment(File attachment) {
        attachments.clear();
        if (attachment != null) {
            attachments.add(attachment);
        }
    }

    /**
     * @return all attachments
     */
    public List<File> getAttachments() {
        return new ArrayList<File>(attachments);
    }

    /**
     * @param files the attachments (replacing the current ones)
     */
    public void setAttachments(List<File> files) {
        attachments.clear();
        if (files != null) {
            for (File f : files) {
                if (f != null) {
                    attachments.add(f);
                }
            }
        }
    }

    /**
     * @return the useTls
     */
    public boolean isUseTls() {
        return useTls;
    }

    /**
     * @param useTls the useTls to set
     */
    public void setUseTls(boolean useTls) {
        this.useTls = useTls;
    }

    /**
     * @return the useSSL
     */
    public boolean isUseSSL() {
        return useSSL;
    }

    /**
     * @param useSSL the useSSL to set
     */
    public void setUseSSL(boolean useSSL) {
        this.useSSL = useSSL;
    }

    /**
     * @return the useSmtps
     */
    public boolean isUseSmtps() {
        return useSmtps;
    }

    /**
     * @param useSmtps the useSmtps to set
     */
    public void setUseSmtps(boolean useSmtps) {
        this.useSmtps = useSmtps;
    }

    private void sendSmptmail() throws MessagingException {
        try {
            Log.Debug(this, "Sending mail via SMTP");
            progress(true);
            MailAuthenticator auth = new MailAuthenticator(username, password);

            Properties properties;
            Session session;
            properties = new Properties();
            properties.put("mail.smtp.localhost", smtpHost);
            properties.put("mail.smtp.host", smtpHost);

            if (useSSL) {
                properties.put("mail.smtp.ssl.enable", true);
                properties.put("mail.smtp.starttls.enable", "true");
//            properties.put("mail.smtp.auth.mechanisms", "XOAUTH2");
//            properties.put(OAuth2SaslClientFactory.OAUTH_TOKEN_PROP, oauthToken);
            }

            properties.put("mail.smtp.port", (smtpPort != null && smtpPort.length() > 1 ? smtpPort : "25"));
            if (username != null) {
                properties.put("mail.smtp.auth", "true");
            }
            if (useTls) {
                properties.put("mail.smtp.starttls.enable", "true");
            }

            session = Session.getInstance(properties, auth);
            if (Log.getLoglevel() == Log.LOGLEVEL_DEBUG) {
                session.setDebug(true);
            }
            // Define message
            MimeMessage message = new MimeMessage(session);

            InternetAddress from = new InternetAddress(senderAddress, MimeUtility.encodeText(senderName != null ? senderName : senderAddress), "UTF-8");
            message.setFrom(from);
            //all recipients, like the SMTPS path (before: only one BCC and no CC at all)
            for (String to : rec) {
                message.addRecipient(Message.RecipientType.TO, new InternetAddress(to));
            }
            for (String c : cc) {
                message.addRecipient(Message.RecipientType.CC, new InternetAddress(c));
            }
            for (String b : bcc) {
                message.addRecipient(Message.RecipientType.BCC, new InternetAddress(b));
            }
            message.setSubject(subject);
            message.setSentDate(new Date());

            // create the message part
            MimeBodyPart messageBodyPart = new MimeBodyPart();
            messageBodyPart.setContent(text, contentType(text));
            //fill message
            //messageBodyPart.setText(text);

            Multipart multipart = new MimeMultipart();
            multipart.addBodyPart(messageBodyPart);

            for (File attachment : attachments) {
                // further parts are the attachments
                messageBodyPart = new MimeBodyPart();
                DataSource source = new FileDataSource(attachment);
                messageBodyPart.setDataHandler(new DataHandler(source));
                messageBodyPart.setFileName(attachment.getName());
                multipart.addBodyPart(messageBodyPart);
            }

            // Put parts in message
            message.setContent(multipart);

            // Send the message (developer mode: only pretend)
            if (!pretend(message)) {
                Transport.send(message);
            }
            sent = true;
            progress(false);
            Log.Debug(this, "Mail sent: " + message);
            if (log == null)
                Popup.notice(Messages.MAIL_SENT + " " + subject + "(" + recipientsAddress + ")");
            else
                log.add(LocalDateTime.now().format(formatter) +" " + Messages.MAIL_SENT + " " + subject + "(" + recipientsAddress + ")" + "\n");
        } catch (Exception messagingException) {

            Log.Debug(this, messagingException.getLocalizedMessage());

            if (log == null)
                Popup.error(messagingException);
            else
                log.add(LocalDateTime.now().format(formatter) +" " + messagingException.getLocalizedMessage() + " " + subject + "(" + recipientsAddress + ")" + "\n");
        }
    }

    /**
     * From http://www.nepherte.be/send-mail-over-smtps-in-java/
     *
     * @throws NoSuchProviderException
     * @throws MessagingException
     */
    private void sendSmptsMail() throws NoSuchProviderException, MessagingException {
        SMTPSSLTransport transport = null;
        try {
            progress(true);
            Log.Debug(this, "Sending mail via SMTPS");
            // create properties
            Properties props = System.getProperties();
            MailAuthenticator auth = new MailAuthenticator(username, password);

            props.put("mail.smtps.auth", Boolean.toString(username != null));
            props.put("mail.smtps.starttls.enable", Boolean.toString(useTls));
// < -- it is important you use the correct port. smtp uses 25, smtps 465 -->
            props.put("mail.smtps.port", (smtpPort != null && smtpPort.length() > 1 ? smtpPort : "465"));
// < -- put the smtps server host address here -->
            props.put("mail.smtps.host", smtpHost);

//
//        props.put("mail.smtp.port", "587");
//        props.put("mail.smtp.auth", (username != null));
//        props.put("mail.smtp.starttls.enable", useTls);
// create session
            Session session = Session.getDefaultInstance(props, auth);
//        session.setDebug(true);

            // Define message
            MimeMessage message = new MimeMessage(session);
            InternetAddress from = new InternetAddress(senderAddress, MimeUtility.encodeText(senderName != null ? senderName : senderAddress), "UTF-8");
            message.setFrom(from);
            message.setSentDate(new Date());

            for (int i = 0; i < rec.size(); i++) {
                String recc = rec.get(i);
                try {
                    message.addRecipient(Message.RecipientType.TO, new InternetAddress(recc));
                } catch (MessagingException messagingException) {
                    Notificator.raiseNotification(messagingException);
                }
            }
            for (int i = 0; i < bcc.size(); i++) {
                String bbc = bcc.get(i);
                try {
                    message.addRecipient(Message.RecipientType.BCC, new InternetAddress(bbc));
                } catch (MessagingException messagingException) {
                    Notificator.raiseNotification(messagingException);
                }
            }
            for (int i = 0; i < cc.size(); i++) {
                String ccc = cc.get(i);
                try {
                    message.addRecipient(Message.RecipientType.CC, new InternetAddress(ccc));
                } catch (MessagingException messagingException) {
                    Notificator.raiseNotification(messagingException);
                }
            }
            message.setSubject(subject);

            // create the message part
            MimeBodyPart messageBodyPart = new MimeBodyPart();

            //fill message
            messageBodyPart.setContent(text, contentType(text));
            //messageBodyPart.setText(text);
            Multipart multipart = new MimeMultipart();
            multipart.addBodyPart(messageBodyPart);

            for (File attachment : attachments) {
                // further parts are the attachments
                messageBodyPart = new MimeBodyPart();
                DataSource source = new FileDataSource(attachment);
                messageBodyPart.setDataHandler(new DataHandler(source));
                messageBodyPart.setFileName(attachment.getName());
                multipart.addBodyPart(messageBodyPart);
            }

            // Put parts in message
            message.setContent(multipart);
            message.saveChanges();
// transport the message
// < -- we will send the message over smtps -->
            if (!pretend(message)) {
                transport = (SMTPSSLTransport) session.getTransport("smtps");
                transport.connect();
                transport.sendMessage(message, message.getAllRecipients());
            }
            sent = true;
            progress(false);
            Log.Debug(this, "Mail sent: " + message);
            if (log == null)
                Popup.notice(Messages.MAIL_SENT + " " + subject + "(" + recipientsAddress + ")");
            else
                log.add(LocalDateTime.now().format(formatter) +" " + Messages.MAIL_SENT + " " + subject + "(" + recipientsAddress + ")" + "\n");
        } catch (Exception messagingException) {
            if (log == null)
                Popup.error(messagingException);
            else
                log.add(LocalDateTime.now().format(formatter) +" " + messagingException.getLocalizedMessage() + " " + subject + "(" + recipientsAddress + ")" + "\n");
            Log.Debug(this, messagingException.getLocalizedMessage());
        } finally {
// close the connection
            if (transport != null) {
                transport.close();
            }
        }
    }

    /**
     * @return the bccAddress
     */
    public String getBccAddress() {
        return bccAddress;
    }

    /**
     * @param bccAddress the bccAddress to set
     */
    public void setBccAddress(String bccAddress) {
        this.bccAddress = bccAddress;
        split(bccAddress, bcc);
    }

    /**
     * @return all BCC recipients
     */
    public List<String> getBccAddresses() {
        return new ArrayList<String>(bcc);
    }

    /**
     * @return all CC recipients
     */
    public List<String> getCcAddresses() {
        return new ArrayList<String>(cc);
    }

    public void addCCAddress(String ccc) {
        cc.add(ccc);
    }

    /**
     * @return the CC recipient(s) as set, may be null
     */
    public String getCCAddress() {
        return ccAddress;
    }

    public void setCCAddress(String cc) {
        this.ccAddress = cc;
        split(cc, this.cc);
    }

    /**
     * @return the senderName
     */
    public String getSenderName() {
        return senderName;
    }

    /**
     * @param senderName the senderName to set
     */
    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    class MailAuthenticator extends Authenticator {

        private final String user;
        private final String password;

        public MailAuthenticator(String user, String password) {
            this.user = user;
            this.password = password;
        }

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            return new PasswordAuthentication(this.user, this.password);
        }
    }

    /**
     * Developer mode (-devmode): nothing is sent, the mail is written to
     * &lt;app folder&gt;/devmode-mails/*.eml instead
     *
     * @param message the finished mail
     * @return true if it was not sent
     */
    static boolean pretend(javax.mail.Message message) {
        if (!mpv5.db.common.ConnectionTypeHandler.DEVMODE) {
            return false;
        }
        try {
            java.io.File dir = new java.io.File(mpv5.Main.MPPATH == null ? System.getProperty("java.io.tmpdir") : mpv5.Main.MPPATH, "devmode-mails");
            dir.mkdirs();
            java.io.File f = new java.io.File(dir, System.currentTimeMillis() + ".eml");
            try (java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                message.writeTo(out);
            }
            Log.Print("Developer mode: mail NOT sent, written to " + f);
            mpv5.YabsViewProxy.instance().addMessage(String.format(Messages.MAIL_DEVMODE.toString(), f.getPath()));
        } catch (Exception e) {
            Log.Debug(SimpleMail.class, e);
        }
        return true;
    }
}
