/*
 *  This file is part of MP.
 *
 *      MP is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      MP is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with MP.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.handler;

import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Group;
import mpv5.db.objects.User;
import mpv5.logging.Log;
import mpv5.utils.date.DateConverter;
import mpv5.utils.numberformat.FormatNumber;
import mpv5.utils.text.TypeConversion;

/**
 * This class holds all form field names and maps them to {@link DatabaseObject}s
 */
public class FormFieldsHandler {

    private final DatabaseObject obj;

    /**
     * Create a new handler for the given object
     * @param obj
     */
    public FormFieldsHandler(DatabaseObject obj) {
        this.obj = obj;
    }

    /**
     * Creates a hash map view to all the object's form fields and their values (which may be other {@link DatabaseObject}s)
     * @return A HashMap<key,value/>
     */
    public synchronized Map<String, Object> getFormFields() {
        HashMap<String, Object> map = new HashMap<String, Object>();
        
        if (obj != null) {
            obj.resolveValueProperties(map);
            List<Object[]> m = obj.getValues2();
            map = new HashMap<String, Object>();
            for (Object[] vals : m) {
                if (vals[1] == null) {
                    vals[1] = "";
                }
                map.put(vals[0].toString().toLowerCase(), vals[1]);
            }

            obj.resolveReferences(map);
        }
        
        return map;
    }

    /**
     * Creates a hash map view to all the object's form fields and their values, including their referenced objects resolved to keys and values.
     * This method is safe to never return null values.
     * @param identifier or NULL
     * @return A HashMap<key,value/>
     */
    public synchronized Map<String, Object> getFormattedFormFields(final String identifier) {
        Map<String, Object> map = getFormFields();
        TreeMap<String, Object> maps = new TreeMap<String, Object>();

        for (Iterator<String> it = map.keySet().iterator(); it.hasNext();) {
            String key = it.next();
            Object o = map.get(key);
        
            String skey;
            if (identifier == null) {
                skey = obj.getType() + "." + key;
            } else {
                skey = identifier + "." + key;
            }    
            if(o == obj){
                Log.Debug(this, "Recursion detected! " + skey);
            }


            if (o == null || String.valueOf(o).equals("null")) {
                maps.put(skey, "");
            } else if (o instanceof DatabaseObject && !(o instanceof Group) && !(o.equals(obj))) {//no recursion please
                maps.putAll(((DatabaseObject) o).getFormFields(skey));
            } else if (o instanceof Boolean) {
                maps.put(skey, TypeConversion.booleanToString((Boolean) o));
            } else if (o instanceof Double || o.getClass() == double.class) {
                maps.put(skey, FormatNumber.formatDezimal((Double) o));
            } else if (o instanceof Date) {
                maps.put(skey, DateConverter.getDefDateString((Date) o));
            } else {
                maps.put(skey, o);
            }
        }
        List<String[]> mapi = mpv5.globals.CompanyInfo.getProperties().getList();
        for (String[] strings : mapi) {
            if (strings[1] != null) {
                maps.put("companyinfo." + strings[0], resolve(strings[0], strings[1], obj));
            }
        }
        //the name of the company for the letterhead: the business name, else the owner (first and last name);
        //companyinfo.name alone is the owner's last name
        maps.put("companyinfo.company", companyName(maps));
        //the VAT ID of the company (stored as companyinfo.account1), required on invoices with
        //reverse charge or intra-community supplies (§ 14a UStG)
        Object vatId = maps.get("companyinfo.account1");
        maps.put("companyinfo.vatid", vatId == null ? "" : vatId);
        //the account holder (the company name if not entered)
        String bankOwner = text(maps.get("companyinfo." + mpv5.utils.export.BankAccount.KEY_OWNER)).trim();
        maps.put("companyinfo." + mpv5.utils.export.BankAccount.KEY_OWNER,
                bankOwner.isEmpty() ? maps.get("companyinfo.company") : bankOwner);
        Object eori = maps.get("companyinfo." + mpv5.utils.export.ZugpferdFile.KEY_EORI);
        maps.put("companyinfo." + mpv5.utils.export.ZugpferdFile.KEY_EORI, eori == null ? "" : eori);
        Object peppolId = maps.get("companyinfo." + mpv5.utils.export.ZugpferdFile.KEY_COMPANY_PEPPOL_ID);
        maps.put("companyinfo." + mpv5.utils.export.ZugpferdFile.KEY_COMPANY_PEPPOL_ID, peppolId == null ? "" : peppolId);

        //small business exemption: the note to print (the legal wording if none is set), empty without it
        try {
            maps.put("companyinfo." + mpv5.utils.export.SmallBusiness.KEY_NOTE,
                    mpv5.utils.export.SmallBusiness.note(mpv5.utils.export.ZugpferdFile.companySettings()));
        } catch (Exception e) {
            Log.Debug(this, e.getMessage());
        }

        mapi = User.getCurrentUser().getProperties().getProperties("template.").getList();
        for (String[] strings : mapi) {
            if (strings[1] != null) {
                maps.put("template." + strings[0], resolve(strings[0], strings[1], obj));
            }
        }
        if (identifier == null && obj != null) {
            try {
                maps.putAll(mpv5.plugin.ExtensionManager.instance().templateFields(obj));
            } catch (Throwable t) {
                Log.Debug(this, t.getMessage());
            }
        }
        return maps;
    }

    /**
     * true while a company / template setting is resolved on this thread:
     * resolving builds the form fields again, which would resolve the settings
     * again - endlessly (StackOverflowError)
     */
    private static final ThreadLocal<Boolean> RESOLVING = new ThreadLocal<Boolean>();

    /**
     * @param key setting name without prefix
     * @param value
     * @param obj
     * @return the value with its variables ([...]) replaced
     */
    static Object resolve(String key, String value, DatabaseObject obj) {
        if (!value.contains("[") || isData(key) || Boolean.TRUE.equals(RESOLVING.get())) {
            return value;
        }
        RESOLVING.set(Boolean.TRUE);
        try {
            return VariablesHandler.parse(value, obj);
        } finally {
            RESOLVING.remove();
        }
    }

    /**
     * @param key setting name without prefix
     * @return true for settings holding data, not template text (e.g. the
     * further bank accounts as JSON)
     */
    static boolean isData(String key) {
        return mpv5.utils.export.BankAccount.KEY_ACCOUNTS.equals(key);
    }

    /**
     * @param maps the form fields with the company info (companyinfo.*)
     * @return companyinfo.business, else companyinfo.firstname and
     * companyinfo.name
     */
    static String companyName(Map<String, Object> maps) {
        String business = text(maps.get("companyinfo.business"));
        if (!business.isEmpty()) {
            return business;
        }
        return (text(maps.get("companyinfo.firstname")) + " " + text(maps.get("companyinfo.name"))).trim();
    }

    private static String text(Object o) {
        return o == null || "null".equals(String.valueOf(o)) ? "" : String.valueOf(o).trim();
    }
}
