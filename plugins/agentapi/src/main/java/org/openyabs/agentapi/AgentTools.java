/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.agentapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.text.MessageFormat;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.function.Consumer;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.User;
import mpv5.logging.Log;
import mpv5.plugin.ExtensionManager;
import mpv5.ui.dialogs.Popup;

/**
 * All an agent can do: the closed list of tools. There is deliberately no tool
 * to delete, cancel, finalize, print or send anything, to run SQL or scripts,
 * to read files or to change settings.
 */
public final class AgentTools {

    /**
     * What the user allows
     */
    public interface Policy {

        /**
         * @return true: agents can only read
         */
        boolean readOnly();
    }

    /**
     * Asks the user in YaBS
     */
    public interface Approver {

        /**
         * @param summary what is about to happen, plain text
         * @return true only if the user agreed
         */
        boolean approve(String summary);

        /**
         * @param key of a text in the summary
         * @param args
         * @return the text in the language of the user; here English
         */
        default String tr(String key, Object... args) {
            return MessageFormat.format(ResourceBundle.getBundle("org.openyabs.agentapi.i18n.messages_en", java.util.Locale.ROOT,
                    AgentTools.class.getClassLoader()).getString(key), args);
        }
    }

    /**
     * Told about every call, also refused ones
     */
    public interface Recorder {

        void called(Tool tool, JsonNode args, ObjectNode result, String refusal);
    }

    interface Action {

        ObjectNode run(Args args) throws Exception;
    }

    /**
     * One tool
     */
    public static final class Tool {

        public final String name;
        public final String title;
        public final String description;
        public final boolean writes;
        public final ObjectNode schema;
        final Action action;

        Tool(String name, String title, boolean writes, String description, ObjectNode schema, Action action) {
            this.name = name;
            this.title = title;
            this.writes = writes;
            this.description = description;
            this.schema = schema;
            this.action = action;
        }

        /**
         * @return the tool as MCP describes it
         */
        public ObjectNode describe() {
            ObjectNode n = Schemas.JSON.createObjectNode();
            n.put("name", name);
            n.put("title", title);
            n.put("description", description);
            n.set("inputSchema", schema);
            ObjectNode a = n.putObject("annotations");
            a.put("title", title);
            a.put("readOnlyHint", !writes);
            a.put("destructiveHint", name.startsWith("update_") || name.equals("record_payment"));
            a.put("openWorldHint", false);
            return n;
        }
    }

    private static final String TYPES = "offer = quote, order = order confirmation, invoice = invoice";

    private final Map<String, Tool> tools = new LinkedHashMap<String, Tool>();
    private final Policy policy;
    private final Approver approver;
    private final Recorder recorder;
    private final AgentService service;
    private final AgentJournal journal;

    public AgentTools(Policy policy, Approver approver, Recorder recorder) {
        this(policy, approver, recorder, o -> { }, null);
    }

    public AgentTools(Policy policy, Approver approver, Recorder recorder, Consumer<DatabaseObject> onChanged) {
        this(policy, approver, recorder, onChanged, null);
    }

    AgentTools(Policy policy, Approver approver, Recorder recorder, Consumer<DatabaseObject> onChanged, AgentJournal journal) {
        this.policy = policy;
        this.approver = approver;
        this.recorder = recorder;
        this.journal = journal;
        this.service = new AgentService(new AgentService.Confirmation() {
            @Override
            public void ask(boolean always, String summary) throws ToolException {
                confirmed(summary);
            }

            @Override
            public String tr(String key, Object... args) {
                return approver.tr(key, args);
            }
        }, onChanged != null ? onChanged : o -> { }, journal);
        register(service);
    }

    private void add(String name, String title, boolean writes, String description, ObjectNode schema, Action action) {
        tools.put(name, new Tool(name, title, writes, description, schema, action));
    }

    /**
     * @return the tools the policy allows
     */
    public Collection<Tool> available() {
        java.util.List<Tool> l = new java.util.ArrayList<Tool>();
        for (Tool t : tools.values()) {
            if (!t.writes || !policy.readOnly()) {
                l.add(t);
            }
        }
        return l;
    }

    /**
     * @return the tools as MCP lists them
     */
    public ArrayNode describe() {
        ArrayNode a = Schemas.JSON.createArrayNode();
        for (Tool t : available()) {
            a.add(t.describe());
        }
        return a;
    }

    /**
     * Every write transaction from an AI agent must be summarized and
     * explicitly confirmed by the user in YaBS.
     */
    private void confirmed(String summary) throws ToolException {
        if (!approver.approve(summary)) {
            throw new ToolException(ToolException.Reason.FORBIDDEN,
                    "The user did not confirm this in YaBS. Nothing was changed. Do not retry unless the user asks for it.");
        }
    }

    /**
     * Rolls back a journaled AI transaction. Synchronized with {@link #call} so
     * rollback cannot race with live AI tool calls.
     */
    synchronized String rollback(AgentJournal.Entry entry) throws Exception {
        if (entry == null) {
            throw ToolException.invalid("No transaction selected.");
        }
        if (entry.rolledBack) {
            throw ToolException.conflict("This transaction was already rolled back.");
        }
        if (!entry.rollbackable) {
            throw ToolException.conflict("Payments cannot be rolled back automatically. Reverse the payment explicitly in YaBS accounting.");
        }
        String note = Popup.silently(() -> service.rollback(entry));
        if (journal != null) {
            journal.markRolledBack(entry.txId, note);
        }
        return note;
    }

    /**
     * Runs a tool. One call at a time.
     *
     * @param name
     * @param args may be null
     * @return the result
     * @throws ToolException if refused; nothing was changed then, unless the
     * message says so
     */
    public synchronized ObjectNode call(String name, JsonNode args) throws ToolException {
        Tool t = tools.get(name);
        if (t == null) {
            throw new ToolException(ToolException.Reason.NOT_FOUND, "There is no tool \"" + name + "\".");
        }
        JsonNode a = args == null || args.isNull() || args.isMissingNode() ? Schemas.JSON.createObjectNode() : args;
        ObjectNode result = null;
        String refusal = null;
        try {
            ExtensionManager em = ExtensionManager.instanceOrNull();
            if (em != null && em.hasGdprSensitivePlugin()) {
                throw new ToolException(ToolException.Reason.FORBIDDEN,
                        "The AI agent interface is disabled because an active plugin handles GDPR-sensitive data.");
            }
            if (t.writes && policy.readOnly()) {
                throw new ToolException(ToolException.Reason.FORBIDDEN,
                        "The user allows reading only (YaBS: Settings > Plugins > AI agents).");
            }
            User u = User.getCurrentUser();
            if (u == null || u.isDefault()) {
                throw new ToolException(ToolException.Reason.FORBIDDEN, "No user is signed in to YaBS.");
            }
            Args checked = new Args(a, "");
            checked.allowOnly(t.schema);
            //never wait for a message box; the approval dialog is our own
            result = Popup.silently(() -> t.action.run(checked));
            return result;
        } catch (ToolException e) {
            refusal = e.getMessage();
            throw e;
        } catch (Exception | LinkageError e) {
            Log.Debug(AgentTools.class, e);
            refusal = "Internal error in YaBS. The change may be incomplete: check the record in YaBS before you try again.";
            throw new ToolException(ToolException.Reason.FAILED, refusal);
        } finally {
            try {
                recorder.called(t, a, result, refusal);
            } catch (RuntimeException e) {
                Log.Debug(AgentTools.class, e);
            }
        }
    }

    // ------------------------------------------------------------------ the list
    private void register(AgentService s) {
        add("get_company_info", "Company and rules", false,
                "The company, the signed-in user, the VAT rates that may be used and whether documents are locked "
                + "(GoBD). Call this first.", Schemas.object(), s::companyInfo);

        ObjectNode o = Schemas.object();
        Schemas.prop(o, "query", "string", "Part of the name, company, city, e-mail address or customer number");
        paging(o);
        add("search_contacts", "Search contacts", false, "Finds customers and suppliers.", o, s::searchContacts);

        o = Schemas.object();
        Schemas.prop(o, "contact_id", "integer", "The id of the contact");
        add("get_contact", "Show contact", false, "One customer or supplier.", Schemas.require(o, "contact_id"), s::getContact);

        o = contactFields();
        Schemas.prop(o, "allow_duplicate", "boolean",
                "Only after the user said that the similar contact found is somebody else");
        add("create_contact", "Create contact", true,
                "Creates a customer or supplier. Search first. last_name or company is required. Never invent data: "
                + "ask the user for a missing address, an invoice needs it.", o, s::createContact);

        o = contactFields();
        Schemas.prop(o, "contact_id", "integer", "The id of the contact");
        add("update_contact", "Change contact", true, "Changes the given fields of a contact, all others stay.",
                Schemas.require(o, "contact_id"), s::updateContact);

        o = Schemas.object();
        Schemas.prop(o, "query", "string", "Part of the name, number or description");
        paging(o);
        add("search_products", "Search products", false, "Finds products and services with their net price and VAT rate.", o, s::searchProducts);

        o = productFields();
        add("create_product", "Create product", true, "Creates a product or service.",
                Schemas.require(o, "name", "price_net"), s::createProduct);

        o = productFields();
        Schemas.prop(o, "product_id", "integer", "The id of the product");
        add("update_product", "Change product", true,
                "Changes the given fields of a product. Existing documents keep their prices.",
                Schemas.require(o, "product_id"), s::updateProduct);

        o = Schemas.object();
        Schemas.choice(o, "type", "The kind of document", AgentService.READ_TYPES);
        Schemas.prop(o, "contact_id", "integer", "Only documents of this contact");
        Schemas.prop(o, "number", "string", "Part of the document number");
        Schemas.prop(o, "from", "string", "Document date from, YYYY-MM-DD");
        Schemas.prop(o, "to", "string", "Document date until, YYYY-MM-DD");
        Schemas.prop(o, "unpaid_only", "boolean", "Only invoices that are neither paid nor cancelled");
        paging(o);
        add("list_documents", "List documents", false, "Lists offers, orders, invoices ..., the newest first.",
                Schemas.require(o, "type"), s::listDocuments);

        o = Schemas.object();
        Schemas.choice(o, "type", "The kind of document", AgentService.READ_TYPES);
        Schemas.prop(o, "document_id", "integer", "The id of the document");
        add("get_document", "Show document", false, "One document with its positions, totals and payments.",
                Schemas.require(o, "type", "document_id"), s::getDocument);

        o = documentFields();
        Schemas.choice(o, "type", TYPES, AgentService.WRITE_TYPES);
        Schemas.prop(o, "contact_id", "integer", "The customer");
        add("create_document", "Create offer, order or invoice", true,
                "Creates an open document. YaBS assigns the number, sets today as document date and computes VAT and "
                + "totals. The user checks, finalizes and sends it in YaBS. Tell the user the totals and all warnings "
                + "of the result. After an error or timeout, look with list_documents before you create it again.",
                Schemas.require(o, "type", "contact_id", "positions"), s::createDocument);

        o = documentFields();
        Schemas.choice(o, "type", TYPES, AgentService.WRITE_TYPES);
        Schemas.prop(o, "document_id", "integer", "The id of the document");
        add("update_document", "Change open document", true,
                "Changes an open document. Refused if it is finalized, issued, paid or cancelled. Given positions "
                + "replace all positions of the document.",
                Schemas.require(o, "type", "document_id"), s::updateDocument);

        o = Schemas.object();
        Schemas.choice(o, "from_type", "The kind of the existing document", "offer", "order");
        Schemas.prop(o, "document_id", "integer", "The id of the existing document");
        Schemas.choice(o, "to_type", "What to create from it", "order", "invoice");
        Schemas.prop(o, "service_date", "string", "Date of the delivery or service, YYYY-MM-DD");
        add("convert_document", "Create order or invoice from document", true,
                "Creates an order from an offer, or an invoice from an offer or order, with the same positions. The "
                + "existing document becomes finished.",
                Schemas.require(o, "from_type", "document_id", "to_type"), s::convertDocument);

        o = Schemas.object();
        Schemas.choice(o, "type", "The kind of invoice", AgentService.PAYABLE_TYPES);
        Schemas.prop(o, "document_id", "integer", "The id of the invoice");
        Schemas.prop(o, "amount", "number", "The amount received, at most the open amount");
        Schemas.prop(o, "date", "string", "The day of the payment, YYYY-MM-DD, not in the future");
        Schemas.prop(o, "note", "string", "e.g. bank transfer");
        add("record_payment", "Record payment", true,
                "Records a payment received on an invoice. The user must always confirm it in a dialog in YaBS.",
                Schemas.require(o, "type", "document_id", "amount", "date"), s::recordPayment);
    }

    private static void paging(ObjectNode o) {
        Schemas.prop(o, "limit", "integer", "Results per page, 1 to " + AgentService.MAX_PAGE + ", default 20");
        Schemas.prop(o, "offset", "integer", "Skip so many results, default 0");
    }

    private static ObjectNode contactFields() {
        ObjectNode o = Schemas.object();
        Schemas.prop(o, "last_name", "string", "Last name of the person");
        Schemas.prop(o, "first_name", "string", "First name");
        Schemas.prop(o, "company", "string", "Company name");
        Schemas.prop(o, "street", "string", "Street and house number");
        Schemas.prop(o, "zip", "string", "Postal code");
        Schemas.prop(o, "city", "string", "City");
        Schemas.prop(o, "country", "string", "Country, e.g. DE");
        Schemas.prop(o, "email", "string", "E-mail address");
        Schemas.prop(o, "phone", "string", "Phone");
        Schemas.prop(o, "mobile", "string", "Mobile phone");
        Schemas.prop(o, "website", "string", "Website");
        Schemas.prop(o, "vat_id", "string", "VAT id, e.g. DE123456789");
        Schemas.prop(o, "payment_term_days", "integer", "Payment term in days, 0 = default");
        Schemas.prop(o, "is_customer", "boolean", "Default true for new contacts");
        Schemas.prop(o, "is_supplier", "boolean", "Default false for new contacts");
        return o;
    }

    private static ObjectNode productFields() {
        ObjectNode o = Schemas.object();
        Schemas.prop(o, "name", "string", "Name");
        Schemas.prop(o, "description", "string", "Description");
        Schemas.prop(o, "price_net", "number", "Sales price without VAT");
        Schemas.prop(o, "cost_net", "number", "Purchase price without VAT");
        Schemas.prop(o, "vat_rate", "number", "VAT rate in percent, one of get_company_info; default: the usual rate");
        Schemas.prop(o, "unit", "string", "e.g. pcs, h");
        Schemas.prop(o, "ean", "string", "EAN / GTIN");
        Schemas.prop(o, "image_base64", "string", "Product image as base64-encoded PNG, JPEG or GIF (max 2 MB decoded); data URL prefix is allowed");
        Schemas.prop(o, "image_name", "string", "Optional display filename for the image (extension is normalized from image content)");
        Schemas.choice(o, "kind", "Default product; only for new products", "product", "service");
        return o;
    }

    private static ObjectNode documentFields() {
        ObjectNode o = Schemas.object();
        Schemas.prop(o, "title", "string", "Short description; default: the number");
        Schemas.prop(o, "text", "string", "Free text of the document");
        Schemas.prop(o, "service_date", "string",
                "Date of the delivery or service, YYYY-MM-DD (required on German invoices); default today");
        Schemas.prop(o, "due_date", "string",
                "Due date, for offers the date until it is valid, YYYY-MM-DD; default: payment term of the customer");
        ObjectNode p = Schemas.prop(o, "positions", "array", "The lines, at least one");
        p.put("minItems", 1);
        p.put("maxItems", AgentService.MAX_POSITIONS);
        p.set("items", position());
        return o;
    }

    static ObjectNode position() {
        ObjectNode i = Schemas.object();
        Schemas.prop(i, "product_id", "integer", "A product: its name, unit, price and VAT rate are the defaults");
        Schemas.prop(i, "description", "string", "Text of the line; required without product_id");
        Schemas.prop(i, "quantity", "number", "Quantity, more than 0");
        Schemas.prop(i, "unit", "string", "e.g. pcs, h");
        Schemas.prop(i, "unit_price_net", "number", "Price per unit without VAT; required without product_id");
        Schemas.prop(i, "vat_rate", "number", "VAT rate in percent; default: customer, product, then the usual rate");
        Schemas.prop(i, "discount_percent", "number", "Discount in percent, 0 to 100");
        return Schemas.require(i, "quantity");
    }
}
