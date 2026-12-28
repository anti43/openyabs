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
package mpv5.db;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.db.objects.User;
import mpv5.plugin.ExtensionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.agentapi.AgentTools;
import org.openyabs.agentapi.ToolException;

/**
 * What an AI agent does in a new installation with the GoBD plugin: customer,
 * product, offer, order, invoice, payment - and what it must not be able to do
 */
class AgentApiWorkflowTest {

    @TempDir
    Path tmp;
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> asked = new ArrayList<String>();
    private boolean answer;
    private boolean confirmAll;
    private AgentTools tools;

    private JsonNode call(String tool, String args) throws Exception {
        return tools.call(tool, json.readTree(args.replace('\'', '"')));
    }

    private String refused(ToolException.Reason reason, String tool, String args) throws Exception {
        ToolException e = assertThrows(ToolException.class, () -> call(tool, args), tool + " " + args);
        assertEquals(reason, e.reason, e.getMessage());
        return e.getMessage();
    }

    private static void money(String expected, JsonNode n, String field) {
        assertEquals(0, new BigDecimal(expected).compareTo(n.path(field).decimalValue()), field + " in " + n);
    }

    @Test
    void anAgentWorks() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(), "needs a display");
        EInvoiceRoundTripTest.newInstallation(tmp);
        ExtensionManager m = ExtensionManager.instance();
        ExtensionManager.Installed gobd = m.register(new org.openyabs.gobd.GobdCompliance());
        assertTrue(mpv5.ui.dialogs.Popup.silently(() -> m.start(gobd)), String.valueOf(gobd.getError()));
        tools = new AgentTools(new AgentTools.Policy() {
            @Override
            public boolean readOnly() {
                return false;
            }

            @Override
            public boolean confirmAll() {
                return confirmAll;
            }
        }, s -> {
            asked.add(s);
            return answer;
        }, (t, a, r, x) -> { });

        JsonNode info = call("get_company_info", "{}");
        assertTrue(info.path("documents_get_locked").asBoolean());
        assertTrue(info.path("vat_rates_percent").toString().contains("19"), info.toString());

        //--- customer: strict arguments, no duplicates
        refused(ToolException.Reason.INVALID, "create_contact", "{'city':'Berlin'}");
        assertTrue(refused(ToolException.Reason.INVALID, "create_contact", "{'last_name':'X','iban':'1'}").contains("iban"));
        JsonNode c = call("create_contact", "{'last_name':'Muster','first_name':'Erika','company':'Muster GmbH','email':'e@muster.example'}");
        int contact = c.path("contact_id").asInt();
        assertTrue(contact > 0 && c.path("is_customer").asBoolean(), c.toString());
        assertFalse(c.path("number").asText().isEmpty(), "customer number");
        assertTrue(refused(ToolException.Reason.CONFLICT, "create_contact", "{'company':'muster gmbh'}").contains("contact_id " + contact));
        refused(ToolException.Reason.CONFLICT, "create_contact", "{'last_name':'Other','email':'E@muster.example'}");
        assertEquals(1, call("search_contacts", "{'query':'muster'}").path("total").asInt());
        assertEquals(0, tools.call("search_contacts", json.createObjectNode().put("query", "' OR '1'='1"))
                .path("total").asInt(), "text is no SQL");

        //--- product and invoice: numbers, VAT and totals by YaBS
        JsonNode p = call("create_product", "{'name':'Beratung','price_net':80.00,'vat_rate':19,'unit':'h','kind':'service'}");
        int product = p.path("product_id").asInt();
        money("80", p, "price_net");
        String base = "{'type':'invoice','contact_id':" + contact + ",'positions':[";
        int before = EInvoiceRoundTripTest.count("items");
        refused(ToolException.Reason.INVALID, "create_document", base + "{'description':'x','quantity':1,'unit_price_net':1,'vat_rate':18}]}");
        refused(ToolException.Reason.INVALID, "create_document", base + "{'description':'x','quantity':-1,'unit_price_net':1}]}");
        refused(ToolException.Reason.INVALID, "create_document", base + "{'description':'x','quantity':'1','unit_price_net':1}]}");
        refused(ToolException.Reason.INVALID, "create_document", base + "]}");
        refused(ToolException.Reason.INVALID, "create_document", base + "{'product_id':" + product + ",'quantity':1}],'number':'RE-1'}");
        refused(ToolException.Reason.NOT_FOUND, "create_document", base + "{'product_id':999999,'quantity':1}]}");
        assertEquals(before, EInvoiceRoundTripTest.count("items"), "nothing is created by a refused call");
        String lines = "{'product_id':" + product + ",'quantity':3},{'description':'Buch','quantity':2,'unit_price_net':20,'vat_rate':7}]";
        JsonNode i = call("create_document", base + lines + "}");
        int invoice = i.path("document_id").asInt();
        money("280.00", i, "net");
        money("48.40", i, "vat");
        money("328.40", i, "gross");
        money("328.40", i, "open_amount");
        assertEquals("open", i.path("status").asText());
        assertFalse(i.path("number").asText().isEmpty());
        assertEquals(2, i.path("positions").size());
        assertEquals(1, i.path("warnings").size(), "the address is missing: " + i.path("warnings"));
        assertTrue(asked.isEmpty(), "drafts need no confirmation");

        String doc = "{'type':'invoice','document_id':" + invoice;
        call("update_contact", "{'contact_id':" + contact + ",'street':'Hauptstr. 5','zip':'50667','city':'Bonn'}");
        i = call("update_document", doc + ",'text':'Danke','service_date':'2026-01-05','positions':[{'product_id':" + product + ",'quantity':2,'discount_percent':10}]}");
        assertEquals(1, i.path("positions").size(), "replaced: " + i);
        money("144.00", i, "net");
        money("27.36", i, "vat");
        assertEquals("2026-01-05", i.path("service_date").asText());
        assertEquals(0, i.path("warnings").size(), i.path("warnings").toString());
        //an offer is no invoice
        refused(ToolException.Reason.NOT_FOUND, "get_document", "{'type':'offer','document_id':" + invoice + "}");

        //--- the user is asked for payments
        String today = LocalDate.now().toString();
        String pay = doc + ",'date':'" + today + "','amount':";
        refused(ToolException.Reason.FORBIDDEN, "record_payment", pay + "71.36}");
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).contains("71.36") && asked.get(0).contains("Muster"), asked.get(0));
        money("171.36", call("get_document", doc + "}"), "open_amount");
        refused(ToolException.Reason.CONFLICT, "record_payment", pay + "171.37}");
        refused(ToolException.Reason.INVALID, "record_payment", pay + "1.001}");
        answer = true;
        money("100.00", call("record_payment", pay + "71.36}"), "open_amount");
        refused(ToolException.Reason.CONFLICT, "update_document", doc + ",'text':'x'}");
        i = call("record_payment", pay + "100}");
        assertEquals("paid", i.path("status").asText());
        refused(ToolException.Reason.CONFLICT, "record_payment", pay + "1}");
        refused(ToolException.Reason.CONFLICT, "update_document", doc + ",'text':'x'}");

        //--- offer, order, invoice; each only once
        JsonNode o = call("create_document", "{'type':'offer','contact_id':" + contact + ",'positions':[" + lines + "}");
        String from = "{'from_type':'offer','document_id':" + o.path("document_id").asInt() + ",'to_type':'order'}";
        JsonNode order = call("convert_document", from);
        assertEquals("order", order.path("type").asText());
        refused(ToolException.Reason.CONFLICT, "convert_document", from);
        String toInvoice = "{'from_type':'order','document_id':" + order.path("document_id").asInt() + ",'to_type':'invoice'}";
        confirmAll = true;
        answer = false;
        refused(ToolException.Reason.FORBIDDEN, "convert_document", toInvoice);
        String shown = asked.get(asked.size() - 1);
        assertTrue(shown.contains("Create invoice from order") && shown.contains("gross 328.40"), shown);
        refused(ToolException.Reason.FORBIDDEN, "create_document", "{'type':'offer','contact_id':" + contact
                + ",'text':'one\\nNet 0.01','due_date':'2099-01-31','positions':[" + lines + "}");
        shown = asked.get(asked.size() - 1);
        assertTrue(shown.contains("Text: one Net 0.01\n") && shown.contains("Due date: 2099-01-31"), "all of it, in its line: " + shown);
        assertEquals(1, call("list_documents", "{'type':'invoice'}").path("total").asInt());
        answer = true;
        JsonNode i2 = call("convert_document", toInvoice);
        money("328.40", i2, "gross");
        assertEquals(today, i2.path("date").asText());
        assertNotEquals(i.path("number").asText(), i2.path("number").asText());
        refused(ToolException.Reason.CONFLICT, "convert_document", toInvoice);
        assertEquals(1, call("list_documents", "{'type':'invoice','unpaid_only':true,'from':'" + today + "','to':'" + today + "'}").path("total").asInt());
        confirmAll = false;

        //--- open in YaBS: hands off
        Item open = (Item) DatabaseObject.getObject(Context.getInvoice(), i2.path("document_id").asInt());
        assertTrue(open.lock());
        String doc2 = "{'type':'invoice','document_id':" + i2.path("document_id").asInt();
        assertTrue(refused(ToolException.Reason.CONFLICT, "update_document", doc2 + ",'text':'x'}").contains("open in YaBS"));
        open.release();
        refused(ToolException.Reason.INVALID, "update_document", doc2 + ",'title':''}");
        assertEquals("x", call("update_document", doc2 + ",'text':'x'}").path("text").asText());

        //--- GDPR-sensitive plugin blocks the agent API completely
        ExtensionManager.Installed sensitive = m.register(new mpv5.plugin.api.YabsExtension() {
            @Override
            public String id() {
                return "test.gdpr.sensitive";
            }

            @Override
            public String name() {
                return "GDPR Test";
            }

            @Override
            public boolean isGdprSensitive() {
                return true;
            }

            @Override
            public void start(mpv5.plugin.api.ExtensionContext ctx) {
            }
        });
        assertNotNull(sensitive);
        try {
            assertTrue(m.hasGdprSensitivePlugin());
            assertTrue(refused(ToolException.Reason.FORBIDDEN, "get_company_info", "{}").contains("GDPR-sensitive"));
        } finally {
            m.setEnabled(sensitive, false);
        }
        assertFalse(m.hasGdprSensitivePlugin());
        call("get_company_info", "{}");

        //--- the rights of the user apply
        int right = User.getCurrentUser().__getInthighestright();
        User.getCurrentUser().setInthighestright(4);
        try {
            refused(ToolException.Reason.FORBIDDEN, "create_contact", "{'last_name':'Neu'}");
            refused(ToolException.Reason.FORBIDDEN, "update_document", doc2 + ",'text':'y'}");
            call("search_contacts", "{}");
        } finally {
            User.getCurrentUser().setInthighestright(right);
        }
        assertEquals(1, EInvoiceRoundTripTest.count("contacts WHERE cname = 'Muster'"));
    }
}
