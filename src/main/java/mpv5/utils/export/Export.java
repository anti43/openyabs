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
package mpv5.utils.export;

import java.awt.Component;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.PDFMergerUtility;

import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.Formattable;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria;
import mpv5.db.objects.Contact;
import mpv5.db.objects.MailMessage;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.globals.GlobalSettings;
import mpv5.globals.Messages;
import mpv5.handler.FormFieldsHandler;
import mpv5.handler.VariablesHandler;
import mpv5.logging.Log;
import mpv5.mail.SimpleMail;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.jobs.Job;
import mpv5.utils.jobs.Waitable;
import mpv5.utils.jobs.Waiter;
import mpv5.utils.print.PrintJob2;

/**
 * The Export class is the primary handler in Yabs to do exporting tasks, such
 * as printing, generating files etc.
 */
public final class Export extends HashMap<String, Object> implements Waitable {

    private static final long serialVersionUID = 1L;
    private static final String EMAIL_PATTERN = "^[_A-Za-z0-9-\\+]+(\\.[_A-Za-z0-9-]+)*@[A-Za-z0-9-]+(\\.[A-Za-z0-9]+)*(\\.[A-Za-z]{2,})$";

    /**
     * Mail a template
     *
     * @param preloadedTemplate
     * @param dataOwner
     * @param to
     * @param log
     */
    /**
     * Mails a document: checks the sender and the recipient first (asks for
     * an address if the contact has none), then the mail template (one is
     * used directly, several to choose, none: send with the document name as
     * subject, if wanted). Nothing is sent without a recipient and a sender.
     *
     * @param preloadedTemplate the document template
     * @param dataOwner the document
     * @param to the contact
     * @param log null: interactive, else messages go there (no questions)
     */
    public static void mail(Template preloadedTemplate, DatabaseObject dataOwner, Contact to, List<String> log) {
        boolean interactive = log == null;
        if (interactive && preloadedTemplate == null) {
            return;
        }
        String sender = mpv5.db.objects.User.getCurrentUser().__getMail();
        if (sender == null || !Pattern.matches(EMAIL_PATTERN, sender.trim())) {
            report(log, dataOwner, Messages.MAIL_NO_SENDER.toString());
            return;
        }
        if (to == null) {
            report(log, dataOwner, Messages.NO_MAIL_DEFINED.toString());
            return;
        }
        if (to.__getMailaddress() == null || !Pattern.matches(EMAIL_PATTERN, to.__getMailaddress().trim())) {
            if (!interactive) {
                report(log, dataOwner, Messages.NO_MAIL_DEFINED.toString());
                return;
            }
            String address = Popup.Enter_Value(String.format(Messages.MAIL_NO_RECIPIENT.toString(), to.__getCname()));
            if (address == null || address.trim().isEmpty()) {
                mpv5.YabsViewProxy.instance().addMessage(Messages.MAIL_CANCELED.toString());
                return;
            }
            address = address.trim();
            if (!Pattern.matches(EMAIL_PATTERN, address)) {
                Popup.notice(String.format(Messages.MAIL_INVALID_ADDRESS.toString(), address));
                return;
            }
            to.setMailaddress(address);//used for this mail
            if (Popup.Y_N_dialog(String.format(Messages.MAIL_SAVE_ADDRESS.toString(), address, to.__getCname()))) {
                to.save(true);
            }
        }
        MailMessage m;
        List<DatabaseObject> templates;
        try {
            templates = DatabaseObject.getObjects(Context.getMessage(),
                    new QueryCriteria("usersids", mpv5.db.objects.User.getCurrentUser().__getIDS()));
        } catch (Exception ex) {
            templates = new java.util.ArrayList<DatabaseObject>();
        }
        if (templates.isEmpty()) {
            if (!interactive) {
                report(log, dataOwner, Messages.MAIL_NO_TEMPLATE_BATCH.toString());
                return;
            }
            if (!Popup.Y_N_dialog(Messages.MAIL_NO_TEMPLATE_ASK.toString())) {
                mpv5.YabsViewProxy.instance().addMessage(Messages.MAIL_CANCELED.toString());
                return;
            }
            //not saved: subject = the document, no text
            m = new MailMessage();
            m.setCname(dataOwner.__getCname());
            m.setDescription("");
        } else if (templates.size() == 1 || !interactive) {
            m = (MailMessage) templates.get(0);
        } else {
            m = (MailMessage) Popup.SelectValue(new java.util.ArrayList<DatabaseObject>(templates), Messages.SELECT_A_TEMPLATE);
            if (m == null) {
                mpv5.YabsViewProxy.instance().addMessage(Messages.MAIL_CANCELED.toString());
                return;
            }
        }
        mail(preloadedTemplate, dataOwner, to, log, m);
    }

    private static void report(List<String> log, DatabaseObject dataOwner, String message) {
        if (log == null) {
            Popup.notice(message);
        } else {
            log.add(dataOwner.getCname() + "->" + message + "\n");
        }
    }

    public static void mail(Template preloadedTemplate, DatabaseObject dataOwner, Contact to, List<String> log, MailMessage m) {
        if (preloadedTemplate == null) {
            return;
        }
        if (log == null && m != null) {
            mailInteractive(preloadedTemplate, dataOwner, to, m);
            return;
        }
        ExportProgress.step(Messages.EXPORT_STEP_MAIL_ATTACH + ": " + dataOwner.__getCname());
        try (AutoCloseable templateScope = mpv5.handler.TemplateHandler.selectionScope()) {
            if (dataOwner instanceof mpv5.db.common.Templateable) {
                mpv5.handler.TemplateHandler.rememberSelection((mpv5.db.common.Templateable) dataOwner, preloadedTemplate);
            }
            mpv5.YabsViewProxy.instance().setWaiting(true);

            if (m != null) {
                Map<String, Object> hm1 = dataOwner.getFormFields();//new FormFieldsHandler(dataOwner).getFormattedFormFields(null);
                File f2 = FileDirectoryHandler.getTempFile(((Formattable) dataOwner).getFormatHandler().toUserString(), "pdf");
                Export ex = new Export(preloadedTemplate);
                ex.putAll(hm1);

                ex.setTemplate(preloadedTemplate.getExFile());
                ex.setTargetFile(f2);

                try {
                    Contact cont = to;
                    if (mpv5.db.objects.User.getCurrentUser().__getMail() != null
                            && cont.__getMailaddress() != null
                            && Pattern.matches(EMAIL_PATTERN, mpv5.db.objects.User.getCurrentUser().__getMail())
                            && Pattern.matches(EMAIL_PATTERN, cont.__getMailaddress())) {
                        SimpleMail pr = new SimpleMail(log);
                        pr.setMailConfiguration(mpv5.db.objects.User.getCurrentUser().getMailConfiguration());
                        pr.setRecipientsAddress(cont.__getMailaddress());
                        pr.setSenderName(User.getCurrentUser().__getFullname());

                        //copies of every mail, e.g. Bcc to an archive mailbox (user settings > mail)
                        pr.setBccAddress(validAddresses(
                                GlobalSettings.hasProperty(KEY_MAIL_BCC) ? GlobalSettings.getProperty(KEY_MAIL_BCC) : null));
                        pr.setCCAddress(validAddresses(
                                GlobalSettings.hasProperty(KEY_MAIL_CC) ? GlobalSettings.getProperty(KEY_MAIL_CC) : null));

                        try {
                            if (!confirmPluginMailWarnings(dataOwner, log)) {
                                return;
                            }
                            //invoices: PDF, e-invoice or both, as configured for the contact
                            Waitable attachments = invoiceAttachments(ex, dataOwner, cont, log);
                            if (attachments == null) {
                                return;//e-invoice data incomplete, already reported
                            }
                            //e.g. a product data sheet: the mail text addresses the recipient
                            Map<String, Object> mailVars = new HashMap<String, Object>(hm1);
                            mailVars.putAll(VariablesHandler.recipientVars(dataOwner, cont));
                            pr.setSubject(VariablesHandler.parse(m.__getCname(), dataOwner, mailVars));
                            pr.setText(VariablesHandler.parse(m.__getDescription(), dataOwner, mailVars));
                            //batch (single mails: mailInteractive)
                            ExportProgress.step(Messages.EXPORT_STEP_MAIL_SEND + ": " + dataOwner.__getCname());
                            new Job(attachments, (Waiter) pr).executeSync();
                        } catch (Exception e) {
                            Popup.error(e);
                        }

                    } else {
                        if (log == null)
                            Popup.notice(Messages.NO_MAIL_DEFINED);
                        else
                            log.add(dataOwner.getCname() + "->" + Messages.NO_MAIL_DEFINED + "\n");
                    }
                } catch (UnsupportedOperationException unsupportedOperationException) {
                    Log.Debug(unsupportedOperationException);

                    if (log == null)
                        Popup.notice(Messages.NOT_POSSIBLE + "\n" + Messages.NO_MAIL_CONFIG);
                    else
                        log.add(dataOwner.getCname() + "->" + Messages.NOT_POSSIBLE + "\n" + Messages.NO_MAIL_CONFIG + "\n");
                }
            }
        } catch (Exception e) {
            Log.Debug(e);
            if (log != null)
                log.add(dataOwner.getCname() + "->" + Messages.ERROR_OCCURED + ":" + e.getMessage() + "\n");
            else
                Popup.error(e);
        } finally {
            mpv5.YabsViewProxy.instance().setWaiting(false);
        }
    }

    /**
     * Checks plugin-registered pre-send e-mail warnings (e.g. unencrypted
     * transmission of Art. 9 GDPR health data). In interactive mode ({@code log == null}),
     * prompts the user for confirmation; in batch mode, records the warning in
     * {@code log} and skips sending so sensitive data are not sent unconfirmed.
     */
    private static boolean confirmPluginMailWarnings(DatabaseObject dataOwner, List<String> log) {
        mpv5.plugin.ExtensionManager em = mpv5.plugin.ExtensionManager.instanceOrNull();
        if (em == null || dataOwner == null) {
            return true;
        }
        List<String> warnings = em.collectMailWarnings(dataOwner);
        if (warnings.isEmpty()) {
            return true;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < warnings.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append(warnings.get(i));
        }
        if (log != null) {
            log.add(dataOwner.__getCname() + " -> " + sb.toString() + "\n");
            return false;
        }
        int choice = javax.swing.JOptionPane.showConfirmDialog(
                null,
                sb.toString(),
                Messages.EXPORT_MAIL.toString(),
                javax.swing.JOptionPane.YES_NO_OPTION,
                javax.swing.JOptionPane.WARNING_MESSAGE);
        if (choice != javax.swing.JOptionPane.YES_OPTION) {
            mpv5.YabsViewProxy.instance().addMessage(Messages.MAIL_PREVIEW_CANCELED.toString());
            return false;
        }
        return true;
    }

    /**
     * A single mail: the attachments are created in the background (with a
     * progress), the mail is shown before it is sent (on the event dispatch
     * thread) and sent in the background
     */
    private static void mailInteractive(final Template preloadedTemplate, final DatabaseObject dataOwner, final Contact cont, final MailMessage m) {
        final String sender = mpv5.db.objects.User.getCurrentUser().__getMail();
        if (sender == null || cont == null || cont.__getMailaddress() == null
                || !Pattern.matches(EMAIL_PATTERN, sender) || !Pattern.matches(EMAIL_PATTERN, cont.__getMailaddress())) {
            Popup.notice(Messages.NO_MAIL_DEFINED);
            return;
        }
        if (!confirmPluginMailWarnings(dataOwner, null)) {
            return;
        }
        final String title = Messages.EXPORT_MAIL + " " + dataOwner.__getCname();
        mpv5.YabsViewProxy.instance().setWaiting(true);
        ExportProgress.run(title, () -> {
            if (dataOwner instanceof mpv5.db.common.Templateable) {
                mpv5.handler.TemplateHandler.rememberSelection((mpv5.db.common.Templateable) dataOwner, preloadedTemplate);
            }
            ExportProgress.step(Messages.EXPORT_STEP_FIELDS);
            Map<String, Object> hm1 = dataOwner.getFormFields();
            File f2 = FileDirectoryHandler.getTempFile(((Formattable) dataOwner).getFormatHandler().toUserString(), "pdf");
            Export ex = new Export(preloadedTemplate);
            ex.putAll(hm1);
            ex.setTemplate(preloadedTemplate.getExFile());
            ex.setTargetFile(f2);
            SimpleMail pr = new SimpleMail(null);
            pr.setMailConfiguration(mpv5.db.objects.User.getCurrentUser().getMailConfiguration());
            pr.setRecipientsAddress(cont.__getMailaddress());
            pr.setSenderName(User.getCurrentUser().__getFullname());
            //copies of every mail, e.g. Bcc to an archive mailbox (user settings > mail)
            pr.setBccAddress(validAddresses(
                    GlobalSettings.hasProperty(KEY_MAIL_BCC) ? GlobalSettings.getProperty(KEY_MAIL_BCC) : null));
            pr.setCCAddress(validAddresses(
                    GlobalSettings.hasProperty(KEY_MAIL_CC) ? GlobalSettings.getProperty(KEY_MAIL_CC) : null));
            //invoices: PDF, e-invoice or both, as configured for the contact
            Waitable attachments = invoiceAttachments(ex, dataOwner, cont, null);
            if (attachments == null) {
                return null;//e-invoice data incomplete, already reported
            }
            //e.g. a product data sheet: the mail text addresses the recipient
            Map<String, Object> mailVars = new HashMap<String, Object>(hm1);
            mailVars.putAll(VariablesHandler.recipientVars(dataOwner, cont));
            pr.setSubject(VariablesHandler.parse(m.__getCname(), dataOwner, mailVars));
            pr.setText(VariablesHandler.parse(m.__getDescription(), dataOwner, mailVars));
            ExportProgress.step(Messages.EXPORT_STEP_MAIL_ATTACH);
            Exception failed = attachments.waitFor();
            List<MailAdditionalAttachment> extras = failed == null
                    ? MailAdditionalAttachment.discover(dataOwner)
                    : java.util.Collections.<MailAdditionalAttachment>emptyList();
            return new Object[]{pr, attachments, failed, extras};
        }, (r, failure) -> {
            mpv5.YabsViewProxy.instance().setWaiting(false);
            if (failure instanceof UnsupportedOperationException) {
                Popup.notice(Messages.NOT_POSSIBLE + "\n" + Messages.NO_MAIL_CONFIG);
                return;
            } else if (failure != null) {
                Popup.error(failure);
                return;
            }
            if (r == null) {
                return;
            }
            final SimpleMail mail = (SimpleMail) r[0];
            final Object object = r[1];
            @SuppressWarnings("unchecked")
            final List<MailAdditionalAttachment> extras = (List<MailAdditionalAttachment>) r[3];
            if (r[2] != null) {
                mail.set(object, (Exception) r[2]);
            } else if (mpv5.ui.dialogs.MailPreviewDialog.confirm(mail, attachmentFiles(object), extras)) {
                //sending takes a moment (the mail server): not on the event dispatch thread
                ExportProgress.background(title, () -> {
                    List<File> extraFiles = MailAdditionalAttachment.resolveSelected(extras);
                    ExportProgress.step(Messages.EXPORT_STEP_MAIL_SEND);
                    if (!extraFiles.isEmpty()) {
                        final List<File> allFiles = new java.util.ArrayList<File>(attachmentFiles(object));
                        allFiles.addAll(extraFiles);
                        mail.set((mpv5.mail.MailAttachments) () -> allFiles, null);
                    } else {
                        mail.set(object, null);
                    }
                    return null;
                }, (v, sendFailure) -> {
                    if (sendFailure != null) {
                        Popup.error(sendFailure);
                    }
                });
            } else {
                mpv5.YabsViewProxy.instance().addMessage(Messages.MAIL_PREVIEW_CANCELED.toString());
            }
        });
    }

    /**
     * @return the files a finished attachment job produced
     */
    static List<File> attachmentFiles(Object object) {
        List<File> files = new java.util.ArrayList<File>();
        if (object instanceof mpv5.mail.MailAttachments) {
            files.addAll(((mpv5.mail.MailAttachments) object).getAttachments());
        } else if (object instanceof Export) {
            files.add(((Export) object).getTargetFile());
        } else if (object instanceof File) {
            files.add((File) object);
        }
        return files;
    }

    /**
     * Global setting: BCC recipient(s) of all mails (";" separated)
     */
    public static final String KEY_MAIL_BCC = "org.openyabs.exportproperty.mailbcc";
    /**
     * Global setting: CC recipient(s) of all mails (";" separated)
     */
    public static final String KEY_MAIL_CC = "org.openyabs.exportproperty.mailcc";
    /**
     * @param lists ";" separated address lists, may be null
     * @return the valid addresses as ";" separated list (invalid ones are
     * logged and left out)
     */
    static String validAddresses(String... lists) {
        StringBuilder b = new StringBuilder();
        for (String list : lists) {
            if (list == null) {
                continue;
            }
            for (String a : list.split(";")) {
                String t = a.trim();
                if (t.isEmpty()) {
                    continue;
                }
                if (mpv5.utils.text.TypeConversion.stringToMail(t) == null) {
                    Log.Debug(Export.class, "Invalid mail address ignored: " + t);
                } else if (!(";" + b + ";").contains(";" + t + ";")) {
                    b.append(b.length() > 0 ? ";" : "").append(t);
                }
            }
        }
        return b.toString();
    }

    /**
     * The attachments of a mail: the template PDF, or for invoices the format
     * configured for the contact ({@link EInvoiceDelivery}).
     *
     * @param pdf renders the template PDF
     * @param dataOwner
     * @param contact the recipient
     * @param log the batch log, null for a single mail
     * @return the job creating the attachments, null if the e-invoice can not
     * be created (reported to the user / batch log)
     */
    static Waitable invoiceAttachments(Export pdf, DatabaseObject dataOwner, Contact contact, List<String> log) {
        //a locked record (e.g. a finalized invoice): the archived original is sent, never a file
        //created again from the template (another document with the same number)
        mpv5.plugin.ExtensionManager.LockedDocument locked = lockedDocument(dataOwner);
        if (locked != null) {
            if (locked.file.isFile()) {
                ExportProgress.step(Messages.LOCKED_DOCUMENT_MAIL_ARCHIVED + " " + locked.file.getName());
                return new ArchivedAttachment(locked.file);
            }
            String text = Messages.LOCKED_DOCUMENT_MAIL_MISSING + " (" + dataOwner.__getCname() + ")\n" + locked.file.getPath();
            if (log == null) {
                try {
                    ExportProgress.onEdtAndWait(() -> {
                        Popup.warn(text);
                        return null;
                    });
                } catch (Exception e) {
                    Log.Debug(e);
                }
            } else {
                log.add(text + "\n");
            }
            return null;
        }
        if (!(dataOwner instanceof mpv5.db.objects.Item) || !ZugpferdFile.supports((mpv5.db.objects.Item) dataOwner)) {
            return pdf;
        }
        mpv5.db.objects.Item item = (mpv5.db.objects.Item) dataOwner;
        EInvoiceDelivery delivery = EInvoiceDelivery.effectiveFor(contact, item);
        if (!delivery.isEInvoice()) {
            return pdf;
        }
        ExportProgress.step(Messages.EXPORT_STEP_EINVOICE_CHECK);
        List<String> problems;
        org.mustangproject.Invoice invoice;
        try {
            invoice = ZugpferdFile.createInvoice(item, delivery.getFormat());
            problems = ZugpferdFile.validate(invoice);
            String buyerVatId = ZugpferdFile.checkBuyerVatId(contact, contact.getInvoiceaddress());
            if (buyerVatId != null) {
                problems.add(buyerVatId);
            }
        } catch (Exception e) {
            Log.Debug(e);
            problems = new java.util.ArrayList<String>();
            problems.add(String.valueOf(e.getLocalizedMessage()));
            invoice = null;
        }
        if (!problems.isEmpty()) {
            //never send an incomplete e-invoice to a customer
            StringBuilder text = new StringBuilder(Messages.EINVOICE_NOT_SENT.toString())
                    .append(" (").append(item.__getCnumber()).append(", ").append(delivery).append("): ")
                    .append(Messages.ZUGFERD_MISSING_DATA);
            for (String problem : problems) {
                text.append("\n - ").append(problem);
            }
            if (log == null) {
                try {
                    //from the background (mail): the progress window hides meanwhile
                    ExportProgress.onEdtAndWait(() -> {
                        Popup.warn(text.toString());
                        return null;
                    });
                } catch (Exception e) {
                    Log.Debug(e);
                }
            } else {
                log.add(text.append("\n").toString());
            }
            return null;
        }
        return new InvoiceMail(pdf, invoice, delivery);
    }

    /**
     * @return the archived original of a record a running plugin locked, null
     * if it is not locked
     */
    static mpv5.plugin.ExtensionManager.LockedDocument lockedDocument(DatabaseObject dataOwner) {
        try {
            return mpv5.plugin.ExtensionManager.instance().lockedDocument(dataOwner);
        } catch (Throwable t) {
            Log.Debug(Export.class, t);
            return null;
        }
    }

    /**
     * The archived original of a locked record as the attachment of a mail
     */
    static final class ArchivedAttachment implements Waitable, mpv5.mail.MailAttachments {

        private final File file;

        ArchivedAttachment(File file) {
            this.file = file;
        }

        @Override
        public Exception waitFor() {
            return file.isFile() ? null : new FileNotFoundException(file.getPath());
        }

        @Override
        public List<File> getAttachments() {
            return java.util.Collections.singletonList(file);
        }
    }

    /**
     * Prints a template
     *
     * @param preloadedTemplate
     * @param dataOwner
     */
    public static void print(final Template preloadedTemplate, final DatabaseObject dataOwner) {
        print(preloadedTemplate, dataOwner, documentName(preloadedTemplate, dataOwner));
    }

    /**
     * Prints a template: the PDF is created with the given name, which is also
     * the name of the print job (a PDF printer suggests it as file name)
     *
     * @param preloadedTemplate
     * @param dataOwner
     * @param name the file name without extension, e.g.
     * "Kontaktdatenblatt-000001-Muster GmbH"
     */
    public static void print(final Template preloadedTemplate, final DatabaseObject dataOwner, final String name) {
        java.util.concurrent.Callable<Object> runnable = new java.util.concurrent.Callable<Object>() {

            @Override
            public Object call() {
                ExportProgress.step(Messages.EXPORT_STEP_FIELDS);
                Map<String, Object> hm1 = dataOwner.getFormFields();//new FormFieldsHandler(dataOwner).getFormattedFormFields(null);
                File f2 = FileDirectoryHandler.getTempFile(name, "pdf");
                final Export ex = new Export(preloadedTemplate);
                ex.putAll(hm1);
                ex.putDataOwner(dataOwner);
                ex.setTemplate(preloadedTemplate.getExFile());
                ex.setTargetFile(f2);
//        new Job(ex, (Waiter) new PrintJob()).execute();

                Exception failed = ex.waitFor();
                if (failed != null || !ex.getTargetFile().isFile() || ex.getTargetFile().length() == 0) {
                    //no broken file to the printer
                    Log.Debug(Export.class, "Not printed: " + failed);
                    Popup.error(failed != null ? failed : new Exception(String.format(Messages.EXPORT_FAILED.toString(),
                            preloadedTemplate.__getCname(), ex.getTargetFile())));
                    return null;
                }
                try {
                    ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                    PrintJob2.print(ex.getTargetFile(), preloadedTemplate.__getPrinter());
                } catch (Exception ex1) {
                    Log.Debug(ex1);
                }
                return null;
            }
        };
        ExportProgress.background(Messages.EXPORT_PRINT + " " + name, runnable, null);
    }

    /**
     * The file name of a document created from a template: kind, number and
     * name, e.g. "Kontaktdatenblatt-000001-Muster GmbH" or
     * "Rechnung-RE-2026-0001"; characters not allowed in file names are
     * replaced
     *
     * @param template
     * @param dataOwner
     * @return the name without extension
     */
    public static String documentName(Template template, DatabaseObject dataOwner) {
        int type = -1;
        try {
            type = Integer.parseInt(String.valueOf(template.__getMimetype()).trim());
        } catch (Exception e) {
            //unknown type: no kind in the name
        }
        String kind = type == mpv5.globals.Constants.TYPE_CONTACT ? Messages.CONTACT_SHEET.toString()
                : type >= 0 ? mpv5.handler.TemplateHandler.getName(type) : "";
        //the plain number: the formatters give e.g. "name (number)" or "name-number (total)"
        String number = "";
        if (dataOwner instanceof Contact) {
            number = ((Contact) dataOwner).__getCNumber();
        } else if (dataOwner instanceof mpv5.db.objects.Item) {
            number = ((mpv5.db.objects.Item) dataOwner).__getCnumber();
        } else if (dataOwner instanceof mpv5.db.objects.Product) {
            number = ((mpv5.db.objects.Product) dataOwner).__getCnumber();
        }
        number = number == null ? "" : number;
        String name;
        if (dataOwner instanceof Contact) {
            Contact c = (Contact) dataOwner;
            String company = c.__getCompany() == null ? "" : c.__getCompany().trim();
            String person = ((c.__getPrename() == null ? "" : c.__getPrename().trim()) + " "
                    + (c.__getCname() == null ? "" : c.__getCname().trim())).trim();
            name = company.isEmpty() ? person : company;
        } else {
            name = dataOwner == null || dataOwner.__getCname() == null ? "" : dataOwner.__getCname().trim();
        }
        return fileName(kind, number, name.equals(number) ? "" : name);
    }

    /**
     * @param parts
     * @return the non empty parts joined with "-", without characters not
     * allowed in file names; "document" if all are empty
     */
    static String fileName(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            //an unknown template type ("<undefined> [99]") is no part of the name
            String t = p == null || p.trim().startsWith("<undefined>") ? "" : p.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
            if (!t.isEmpty()) {
                b.append(b.length() > 0 ? "-" : "").append(t);
            }
        }
        String n = b.length() > 0 ? b.toString() : "document";
        return n.length() > 120 ? n.substring(0, 120).trim() : n;
    }

    public static File print2(Template preloadedTemplate, DatabaseObject dataOwner, HashMap<String, Object> hm) {
        ExportProgress.step(Messages.EXPORT_STEP_FIELDS + ": " + dataOwner.__getCname());
        Map<String, Object> hm1 = dataOwner.getFormFields();//new FormFieldsHandler(dataOwner).getFormattedFormFields(null);
        File f2 = FileDirectoryHandler.getTempFile("pdf");
        final Export ex = new Export(preloadedTemplate);
        ex.putAll(hm1);
        ex.putAll(hm);
        ex.setTemplate(preloadedTemplate.getExFile());
        ex.setTargetFile(f2);
        ex.waitFor();
        return ex.getTargetFile();
    }

    /**
     * Prints collected pages at one time
     *
     * @param prints
     * @param Printer
     */
    public static void print3(final List<File> prints, final String Printer) {
        ExportProgress.background(Messages.EXPORT_PRINT + " (" + prints.size() + ")", () -> {
            try {
                ExportProgress.step(Messages.EXPORT_STEP_MERGE);
                File merged = mergeFiles(prints);
                ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                PrintJob2.print(merged, Printer);
            } catch (Exception fileNotFoundException) {
                Popup.error(fileNotFoundException);
                Log.Debug(fileNotFoundException);
            }
            return null;
        }, null);
    }

    /**
     * Print multiple templates
     *
     * @param preloadedTemplate
     * @param dataOwner
     */
    public static void print(final Template[] preloadedTemplate, final DatabaseObject dataOwner) {
        if (preloadedTemplate == null || preloadedTemplate.length == 0) {
            return;
        }
        ExportProgress.background(Messages.EXPORT_PRINT + " " + documentName(preloadedTemplate[0], dataOwner), () -> {
            try {
                ExportProgress.step(Messages.EXPORT_STEP_FIELDS);
                dataOwner.getFormFields();
                File merged = createMergedFile(preloadedTemplate, dataOwner);
                if (merged == null) {
                    throw new FileNotFoundException("The documents could not be merged");
                }
                ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                PrintJob2.print(merged, preloadedTemplate[0].__getPrinter());
            } catch (Exception ex) {
                Popup.error(ex);
                Log.Debug(ex);
            }
            return null;
        }, null);
    }

    /**
     * Creates one PDF of the given templates, filled with the data of the
     * dataOwner, in the given order (e.g. the invoice followed by the order
     * confirmation). Runs on the calling thread.
     *
     * @param templates
     * @param dataOwner
     * @return the merged temporary PDF, or null if none could be created
     */
    public static File createMergedFile(Template[] templates, DatabaseObject dataOwner) {
        return createMergedFile(templates, dataOwner, false);
    }

    /**
     * Merges the rendered PDFs of the given templates for one record.
     *
     * @param templates
     * @param dataOwner
     * @param embedAllFonts true to embed all fonts into each part (required for PDF/A-3, e.g. ZUGFeRD)
     * @return the merged temporary PDF, or null if none could be created
     */
    public static File createMergedFile(Template[] templates, DatabaseObject dataOwner, boolean embedAllFonts) {
        List<File> files = new ArrayList<File>();
        for (Template template : templates) {
            if (template == null) {
                continue;
            }
            File f2 = FileDirectoryHandler.getTempFile("pdf");
            Export ex = new Export(template);
            ex.putAll(dataOwner.getFormFields());
            ex.putDataOwner(dataOwner);
            //a part of the merged file (e.g. the order confirmation): no issued document of the record
            ex.setDraft(true);
            ex.setEmbedAllFonts(embedAllFonts);
            try {
                ex.processData(f2);
                if (f2.exists() && f2.length() > 0) {
                    files.add(f2);
                } else {
                    Log.Debug(Export.class, "No file created for template " + template);
                }
            } catch (ExportFailedException failed) {
                //not created: say why, instead of using an empty file
                Popup.notice(failed.getMessage());
            } catch (Exception ex1) {
                Log.Debug(ex1);
            }
        }
        if (files.isEmpty()) {
            return null;
        }
        if (files.size() == 1) {
            return files.get(0);
        }
        ExportProgress.step(Messages.EXPORT_STEP_MERGE);
        File merged = mergeFiles(files);
        for (File part : files) {
            part.delete();
        }
        return merged;
    }

    static File mergeFiles(List<File> p) {
        try {
            PDFMergerUtility merger = new PDFMergerUtility();
            for (File input : p) {
                merger.addSource(input);
            }
            File f = FileDirectoryHandler.getTempFile("pdf");
            merger.setDestinationFileName(f.getAbsolutePath());
            merger.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
            return f;
        } catch (Exception e) {
            Log.Debug(e);
        }
        return null;
    }

    /**
     * Creates the PDF of the template (e.g. for the preview) off the event
     * dispatch thread and hands it to the waiter on it. The steps (form
     * fields and scripts, template, PDF) are shown in a progress window if
     * it takes a moment, their times are logged.
     *
     * @param template loads the template (in the background), may return
     * null if there is none
     * @param dataOwner
     * @param waiter gets the {@link Export} with the created file, e.g. a
     * {@link mpv5.ui.panels.PreviewWaiter}
     */
    public static void createFileWithProgress(final java.util.concurrent.Callable<Template> template,
            final DatabaseObject dataOwner, final Waiter waiter) {
        String title = Messages.ACTION_PREVIEW + (dataOwner != null ? " " + dataOwner.__getCname() : "");
        ExportProgress.run(title, () -> {
            if (dataOwner != null) {
                ExportProgress.step(Messages.EXPORT_STEP_FIELDS);
                dataOwner.getFormFields();
            }
            ExportProgress.step(Messages.EXPORT_STEP_TEMPLATE);
            Template t = template.call();
            if (t == null) {
                throw new FileNotFoundException(Messages.NO_TEMPLATE_LOADED.toString());
            }
            Waitable file = createFile(t, dataOwner);
            if (waiter instanceof mpv5.ui.panels.PreviewWaiter && file instanceof Export) {
                //a preview is no issued document: not finalized (GoBD), no e-invoice
                ((Export) file).setDraft(true);
            }
            Job job = new Job(file, waiter);
            job.doInBackground();
            return job;
        }, (job, failure) -> {
            if (job != null) {
                ExportProgress.step(waiter instanceof mpv5.ui.panels.PreviewWaiter ? Messages.EXPORT_STEP_OPEN : Messages.EXPORT_STEP_SAVE);
                job.done();
            } else if (failure != null) {
                mpv5.YabsViewProxy.instance().addMessage(failure.getMessage(), java.awt.Color.YELLOW);
            }
        });
    }

    /**
     * Create a {@link Waitable} which is able to create a file PDF
     *
     * @param preloadedTemplate
     * @param dataOwner
     * @return
     */
    public static Waitable createFile(Template preloadedTemplate, DatabaseObject dataOwner) {
        return createFile(null, preloadedTemplate, dataOwner);
    }

    /**
     * Create a {@link Waitable} which is able to create a file ODT
     *
     * @param preloadedTemplate
     * @param dataOwner
     * @return
     */
    public static Waitable sourceFile(Template preloadedTemplate, DatabaseObject dataOwner) {
        return sourceFile(null, preloadedTemplate, dataOwner);
    }

    /**
     * Create a {@link Waitable} which is able to create a file PDF
     *
     * @param aname
     * @param preloadedTemplate
     * @param dataOwner
     * @return
     */
    public static Waitable createFile(String aname, Template preloadedTemplate, DatabaseObject dataOwner) {
        Map<String, Object> hm1 = null;
        if (dataOwner != null) {
            hm1 = dataOwner.getFormFields();
        }
        File f2;
        if (aname == null) {
            f2 = FileDirectoryHandler.getTempFile("pdf");
        } else {
            f2 = FileDirectoryHandler.getTempFile(aname, "pdf");
        }
        Export ex = new Export(preloadedTemplate);
        if (dataOwner != null) {
            ex.putAll(hm1);
        }
        ex.putDataOwner(dataOwner);
        ex.setTemplate(preloadedTemplate.getExFile());
        ex.setTargetFile(f2);
        Log.Debug(Export.class, "createFile target file: " + f2);
        return ex;
    }

    /**
     * Create a {@link Waitable} which is able to create a file ODT
     *
     * @param aname
     * @param preloadedTemplate
     * @param dataOwner
     * @return
     */
    public static Waitable sourceFile(String aname, Template preloadedTemplate, DatabaseObject dataOwner) {
        Map<String, Object> hm1 = dataOwner == null
                ? new FormFieldsHandler(null).getFormattedFormFields(null)
                : dataOwner.getFormFields();
        File f2;
        if (aname == null) {
            f2 = FileDirectoryHandler.getTempFile("odt");
        } else {
            f2 = FileDirectoryHandler.getTempFile(aname, "odt");
        }

        Export ex = new Export(preloadedTemplate);
        ex.putAll(hm1);
        ex.setTemplate(preloadedTemplate.getExFile());
        ex.setTargetFile(f2);
        return ex;
    }

    /**
     * Create a {@link Waitable} which is able to create a file PDF
     *
     * @param aname
     * @param preloadedTemplate
     * @param dataOwner
     * @param adddata
     * @return
     */
    public static Waitable createFile(String aname, Template preloadedTemplate, DatabaseObject dataOwner, HashMap<String, Object> adddata) {
        Map<String, Object> hm1 = dataOwner.getFormFields();//new FormFieldsHandler(dataOwner).getFormattedFormFields(null);
        File f2;
        if (aname == null) {
            f2 = FileDirectoryHandler.getTempFile("pdf");
        } else {
            f2 = FileDirectoryHandler.getTempFile(aname, "pdf");
        }
        Export ex = new Export(preloadedTemplate);
        ex.putAll(hm1);
        ex.putAll(adddata);
        ex.setTemplate(preloadedTemplate.getExFile());
        ex.setTargetFile(f2);
        return ex;
    }

    /**
     * Create a {@link Waitable} which is able to create a file ODT
     *
     * @param aname
     * @param preloadedTemplate
     * @param dataOwner
     * @param adddata
     * @return
     */
    public static Waitable sourceFile(String aname, Template preloadedTemplate, DatabaseObject dataOwner, HashMap<String, Object> adddata) {
        Map<String, Object> hm1 = dataOwner.getFormFields();//new FormFieldsHandler(dataOwner).getFormattedFormFields(null);
        File f2;
        if (aname == null) {
            f2 = FileDirectoryHandler.getTempFile("odt");
        } else {
            f2 = FileDirectoryHandler.getTempFile(aname, "odt");
        }

        Export ex = new Export(preloadedTemplate);
        ex.putAll(hm1);
        ex.putAll(adddata);
        ex.setTemplate(preloadedTemplate.getExFile());
        ex.setTargetFile(f2);
        return ex;
    }

    /**
     * (Pre)load a template. Do not run this from the EDT, as the fetching of
     * the templatefile from the database might take a while.
     *
     * @param dataOwner
     * @return
     * @deprecated DO NOT use this anymore, will always return NULL
     */
    public static Template loadTemplate(final DatabaseObject dataOwner) {
//        Template preloadedTemplate;
//        preloadedTemplate = TemplateHandler.loadTemplate(dataOwner);
//        Exportable preloadedExportFile;
//        if (preloadedTemplate != null) {
//            try {
//                preloadedExportFile = preloadedTemplate.getExFile();
//            } catch (Exception e) {
//                Log.Debug(e);
//            }
//        }
        return null;
    }

    /*
     * Prints a screen capture of the given component
     */
    public static void print(final Component c) {
        new PrintJob2(c);
    }

    /**
     * Generates a waiter for export
     *
     * @param targetFile
     * @return
     */
    public static Waiter wait(final File targetFile) {
        return wait(targetFile, null);
    }

    /**
     * Generates a waiter for export that associates the written file with the
     * owning record (e.g. for GoBD finalization of merged PDFs).
     *
     * @param targetFile
     * @param dataOwner
     * @return
     */
    public static Waiter wait(final File targetFile, final DatabaseObject dataOwner) {
        return new Waiter() {

            @Override
            public void set(Object object, Exception exceptions) throws Exception {
                if (exceptions == null) {
                    if (object instanceof Export) {
                        FileDirectoryHandler.copyFile2(((Export) object).getTargetFile(), targetFile);
                        DatabaseObject owner = ((Export) object).getDob();
                        mpv5.handler.Activity.file(targetFile, owner != null ? owner : dataOwner);
                    } else if (object instanceof File) {
                        FileDirectoryHandler.copyFile2((File) object, targetFile);
                        mpv5.handler.Activity.file(targetFile, dataOwner);
                    } else {
                        Log.Debug(this, "Not a file: " + String.valueOf(object));
                    }
                } else {
                    Notificator.raiseNotification(exceptions, false);
                    Log.Debug(exceptions);
                }
            }
        };
    }

    private Exportable fromFile;
    private File toFile;
    private final Template template;
    private DatabaseObject dob;
    private boolean embedAllFonts;

    /**
     * @param t
     */
    public Export(Template t) {
        super();
        this.template = t;
        setTemplate(t.getExFile());
    }

    /**
     * @return the template used by this export
     */
    public Template getTemplate() {
        return template;
    }

    /**
     * Add the data, must be key - value pairs
     *
     * @param data
     */
    public void addData(String[][] data) {
        for (int i = 0; i < data.length; i++) {
            String[] strings = data[i];
            super.put(strings[0], strings[1]);
        }
    }

    /**
     * Set the file to be filled.. not required to be called explicitely
     *
     * @param <T>
     * @param templateFile
     */
    public <T extends Exportable> void setTemplate(T templateFile) {
        this.fromFile = templateFile;
    }

    /**
     * Exports the given data to the target file using the given template file.
     * <br/>
     *
     * @param toFile The target file. If the file exists, will be overwritten if
     *               possible.
     * @throws NodataFoundException  If no data has been previously added
     * @throws FileNotFoundException If no file was given as template
     */
    public void processData(File toFile) throws NodataFoundException, FileNotFoundException {
        if (this.isEmpty()) {
//            throw new NodataFoundException();
//            return;
        }

        if (fromFile == null) {
            throw new FileNotFoundException("You must call setFile(Exportable file) first!");
        } else if (!this.fromFile.exists()) {
            throw new FileNotFoundException(fromFile.getPath());
        }
        synchronized (fromFile) {
            if (toFile.exists()) {
                toFile.delete();
                Log.Debug(this, "File exists, will be replaced: " + toFile);
            } else {
                toFile.getParentFile().mkdirs();
            }

            fromFile.setTarget(toFile);
            fromFile.setData(this);
            fromFile.setTemplate(template);
            fromFile.setEmbedAllFonts(embedAllFonts);
            fromFile.setFailure(null);
            fromFile.run();//dont call this on another thread; Exportable is _NOT_ threadsafe
            Exception failure = fromFile.getFailure();
            fromFile.reset();
            if (failure != null) {
                String name = template != null ? template.__getCname() : fromFile.getName();
                throw new ExportFailedException(
                        String.format(Messages.EXPORT_FAILED.toString(), name, OdtPdfCompat.describeFailure(failure)),
                        failure);
            }
        }
        if (toFile.exists()) {
            if (draft) {
                mpv5.handler.Activity.draftFile(toFile, dob);
            } else {
                mpv5.handler.Activity.file(toFile, dob);
            }
        }
    }

    @Override
    public Exception waitFor() {
        try {
            Log.Debug(Export.class, "processData to " + getTargetFile());
            processData(getTargetFile());
        } catch (Exception ex) {
            return ex;
        }
        return null;
    }

    /**
     * The target file. If the file exists, will be overwritten if possible.
     *
     * @param toFile the toFile to set
     */
    public void setTargetFile(File toFile) {
        this.toFile = toFile;
    }

    /**
     * @return the toFile
     */
    public File getTargetFile() {
        return toFile;
    }

    /**
     * @param embedAllFonts true to embed every font into the created PDF
     * (required for PDF/A, e.g. ZUGFeRD)
     */
    private boolean draft;

    /**
     * @param draft true: the file is a preview or an intermediate file, not
     * an issued document ({@link mpv5.handler.Activity#draftFile})
     */
    public void setDraft(boolean draft) {
        this.draft = draft;
    }

    public void setEmbedAllFonts(boolean embedAllFonts) {
        this.embedAllFonts = embedAllFonts;
    }

    private void putDataOwner(DatabaseObject dataOwner) {
        this.dob = dataOwner;
    }

    public DatabaseObject getDob() {
        return dob;
    }
}
