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
package mpv5.handler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.objects.ActivityList;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Conversation;
import mpv5.db.objects.Group;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.User;
import mpv5.globals.GlobalSettings;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.utils.date.DateConverter;
import mpv5.utils.numberformat.FormatNumber;

/**
 *
 */
public abstract class VariablesHandler {

    //generic
    /**
     * Contains generic variables for any
     * {@link DatabaseObject}
     */
    public static enum GENERIC_VARS {

        YEAR("[YEAR]"),
        MONTH("[MONTH]"),
        QUARTER("[QUARTER]"),
        MONTH_NAME("[MONTH_NAME]"),
        OBJECT_MONTH("[OBJECT_MONTH]"),
        OBJECT_YEAR("[OBJECT_YEAR]"),
        GROUP("[GROUP_NAME]"),
        CREATE_USER("[CREATE_USER]"),
        CURRENT_USER("[CURRENT_USER]"),
        DATENUMERIC("[DATENUMERIC]"),
        YEAR_SHORT("[YEAR_SHORT]"),
        DAY("[DAY]");
        private String val;

        GENERIC_VARS(String value) {
            val = value;
        }

        @Override
        public String toString() {
            return val;
        }
    }

    public static enum GENERIC_VARS_FORMAT {

        YEAR("[YEAR]"),
        MONTH("[MONTH]"),
        QUARTER("[QUARTER]"),
        GROUP("[GROUP_NAME]"),
        CURRENT_USER("[CURRENT_USER]"),
        YEAR_SHORT("[YEAR_SHORT]");
        private String val;

        GENERIC_VARS_FORMAT(String value) {
            val = value;
        }

        @Override
        public String toString() {
            return val;
        }
    }

    //special
    /**
     * Determines the specific variables for the given
     * {@link DatabaseObject}
     *
     * @param target
     * @return
     * @deprecated
     */
    public static String[] getSpecialVarsOf(DatabaseObject target) {
        return specialVarsOf(target, target.getValues());
    }

    private static String[] specialVarsOf(DatabaseObject target, List<String[]> vars) {
        String[] svars = new String[vars.size()];
        if (!(target instanceof SubItem)) {//No subitems, takes ages
            for (int i = 0; i < vars.size(); i++) {
                String[] method = vars.get(i);
                svars[i] = "[" + method[0] + "]";
            }
        } else {
            return new String[0];
        }
        return svars;
    }

    /**
     * Generates an array containing all available variables
     * and values for the specific {@link DatabaseObject}
     *
     * @param target
     * @return
     */
    public static synchronized List<String[]> resolveVarsFor(final DatabaseObject target) {
        return resolveVarsFor(target, target.getFormFields());
    }

    /**
     * Generates an array containing all available variables
     * and values for the specific {@link DatabaseObject}
     *
     * @param target
     * @param preResolvedVars
     * @return
     */
    public static synchronized List<String[]> resolveVarsFor(final DatabaseObject target, Map preResolvedVars) {
        Log.Debug(VariablesHandler.class, "..................>\n\n" + preResolvedVars);
        Log.Debug(VariablesHandler.class, "Resolving vars for " + target.getContext() + "#" + target.__getIDS() + ".." + target.getClass());

        List<String[]> vars = new ArrayList<String[]>();
        GENERIC_VARS[] gens = GENERIC_VARS.values();
        int i;
        for (i = 0; i < gens.length; i++) {
            VariablesHandler.GENERIC_VARS generic_vars = gens[i];
            String varName = generic_vars.toString();
            String varValue = "";
            try {
                if (varName.equals(GENERIC_VARS.CREATE_USER.toString())) {
                    varValue = User.getUsername(target.__getIntaddedby());
                } else if (varName.equals(GENERIC_VARS.CURRENT_USER.toString())) {
                    varValue = User.getUsername(mpv5.db.objects.User.getCurrentUser().__getIDS());
                } else if (varName.equals(GENERIC_VARS.GROUP.toString())) {
                    varValue = Group.getObject(Context.getGroup(), target.__getGroupsids()).__getCname();
                } else if (varName.equals(GENERIC_VARS.MONTH.toString())) {
                    varValue = DateConverter.getMonth();
                } else if (varName.equals(GENERIC_VARS.MONTH_NAME.toString())) {
                    varValue = DateConverter.getMonthName();
                } else if (varName.equals(GENERIC_VARS.QUARTER.toString())) {
                    varValue = String.valueOf(DateConverter.getQuarter());
                } else if (varName.equals(GENERIC_VARS.YEAR.toString())) {
                    varValue = DateConverter.getYear();
                } else if (varName.equals(GENERIC_VARS.YEAR_SHORT.toString())) {
                    varValue = String.valueOf(DateConverter.getYear()).substring(2);
                } else if (varName.equals(GENERIC_VARS.OBJECT_MONTH.toString())) {
                    varValue = DateConverter.getMonthName(target.__getDateadded());
                } else if (varName.equals(GENERIC_VARS.OBJECT_YEAR.toString())) {
                    varValue = DateConverter.getYearName(target.__getDateadded());
                } else if (varName.equals(GENERIC_VARS.DATENUMERIC.toString())) {
                    varValue = DateConverter.getDateNumeric();
                } else if (varName.equals(GENERIC_VARS.DAY.toString())) {
                    varValue = DateConverter.getDayOfMonth();
                }
            } catch (Exception ex) {
                Log.Debug(VariablesHandler.class, ex.getMessage());
            }
            vars.add(new String[]{varName, varValue});
        }
        //the values once: they were read again (all getters by reflection) for every field
        List<String[]> vals = target.getValues();
        String[] specs = specialVarsOf(target, vals);//fixme evt remove
        Log.Debug(VariablesHandler.class, "..xxxx>\n\n" + Arrays.asList(specs));

        Iterator iterator = preResolvedVars.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry mapEntry = (Map.Entry) iterator.next();
            vars.add(new String[]{"[" + String.valueOf(mapEntry.getKey()).toUpperCase() + "]", String.valueOf(mapEntry.getValue())});
        }
        int j;
        for (j = 0; j < specs.length; j++) {
            String varName = specs[j];
            String varValue = "";

            for (String[] value : vals) {
                if (value[0].equalsIgnoreCase(varName.substring(1, varName.length() - 1))) {
                    varValue = value[1];
                }
            }
            vars.add(new String[]{varName, varValue});
        }

        if (target instanceof Item) {
            try {
                Contact c = (Contact) DatabaseObject.getObject(Context.getContact(), ((Item) target).__getContactsids());

                vars.add(new String[]{"[contact.cname]", c.__getCname()});
                vars.add(new String[]{"[contact.cnumber]", c.__getCNumber()});
                vars.add(new String[]{"[contact.company]", c.__getCompany()});
                vars.add(new String[]{"[contact.prename]", c.__getPrename()});
                vars.add(new String[]{"[contact.title]", c.__getTitle()});
                vars.add(new String[]{"[contact.country]", c.__getCountry()});
                vars.add(new String[]{"[grosvaluef]", FormatNumber.formatLokalCurrency(((Item) target).getGrossAmount())});
                vars.add(new String[]{"[type]", Item.getTypeString(((Item) target).__getInttype())});

                if (c.__getisMale()) {
                    vars.add(new String[]{"[contact.gender]", Messages.CONTACT_TYPE_MALE.getValue()});
                    vars.add(new String[]{"[contact.intro]", Messages.CONTACT_INTRO_MALE.getValue()});
                } else {
                    vars.add(new String[]{"[contact.gender]", Messages.CONTACT_TYPE_FEMALE.getValue()});
                    vars.add(new String[]{"[contact.intro]", Messages.CONTACT_INTRO_FEMALE.getValue()});
                }

            } catch (NodataFoundException ex) {
                Log.Debug(VariablesHandler.class, ex.getMessage());
            }
        }

        if (target instanceof Conversation) {
            try {
                Contact c = (Contact) DatabaseObject.getObject(Context.getContact(), ((Conversation) target).__getContactsids());
                vars.add(new String[]{"[contact.cname]", c.__getCname()});
                vars.add(new String[]{"[contact.company]", c.__getCompany()});
                vars.add(new String[]{"[contact.prename]", c.__getPrename()});
                vars.add(new String[]{"[contact.title]", c.__getTitle()});
                vars.add(new String[]{"[contact.country]", c.__getCountry()});
                vars.add(new String[]{"[type]", Messages.TYPE_CONVERSATION.toString()});

            } catch (NodataFoundException ex) {
                Log.Debug(VariablesHandler.class, ex.getMessage());
            }
        }

        if (target instanceof ActivityList) {
            try {
                Contact c = (Contact) DatabaseObject.getObject(Context.getContact(), ((ActivityList) target).__getContactsids());

                vars.add(new String[]{"[contact.cname]", c.__getCname()});
                vars.add(new String[]{"[contact.company]", c.__getCompany()});
                vars.add(new String[]{"[contact.prename]", c.__getPrename()});
                vars.add(new String[]{"[contact.title]", c.__getTitle()});
                vars.add(new String[]{"[contact.country]", c.__getCountry()});
                vars.add(new String[]{"[type]", Messages.TYPE_ACTIVITY.toString()});

            } catch (NodataFoundException ex) {
                Log.Debug(VariablesHandler.class, ex.getMessage());
            }
        }
        if (Log.isDebugging()) {
            for (String[] strings : vars) {
                Log.Debug(target, Arrays.asList(strings));
            }
        }

        return vars;
    }

    /**
     * The contact variables ([contact.cname], [contact.intro], ...) of the
     * recipient of a mail, for records without an own contact (e.g. the data
     * sheet of a product): their mail text would keep the variables otherwise.
     * Records with an own contact (documents, conversations, activity lists)
     * resolve these variables themselves.
     *
     * @param source the record that is sent
     * @param recipient the recipient of the mail, may be null
     * @return the variables (without brackets) and values, empty if not needed
     */
    public static Map<String, Object> recipientVars(DatabaseObject source, Contact recipient) {
        Map<String, Object> vars = new java.util.LinkedHashMap<String, Object>();
        if (recipient == null || source instanceof Item || source instanceof Conversation || source instanceof ActivityList) {
            return vars;
        }
        vars.put("contact.cname", nn(recipient.__getCname()));
        vars.put("contact.cnumber", nn(recipient.__getCNumber()));
        vars.put("contact.company", nn(recipient.__getCompany()));
        vars.put("contact.prename", nn(recipient.__getPrename()));
        vars.put("contact.title", nn(recipient.__getTitle()));
        vars.put("contact.country", nn(recipient.__getCountry()));
        if (recipient.__getisMale()) {
            vars.put("contact.gender", Messages.CONTACT_TYPE_MALE.getValue());
            vars.put("contact.intro", Messages.CONTACT_INTRO_MALE.getValue());
        } else {
            vars.put("contact.gender", Messages.CONTACT_TYPE_FEMALE.getValue());
            vars.put("contact.intro", Messages.CONTACT_INTRO_FEMALE.getValue());
        }
        return vars;
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    /**
     * Replaces each variable in the text with the according
     * values from the {@link DatabaseObject} and evaluates
     * scripts
     *
     * @param text
     * @param source
     * @return
     */
    public static synchronized String parse(String text, final DatabaseObject source) {
        return parse(text, source, source.getFormFields());
    }

    /**
     * Replaces each variable in the text with the according
     * values from the {@link DatabaseObject} and evaluates
     * scripts
     *
     * @param text
     * @param source
     * @param preResolvedVars
     * @return
     */
    public static synchronized String parse(String text, final DatabaseObject source, Map preResolvedVars) {
        //every variable is written [NAME]: without "[" only the scripts are left
        List<String[]> c = text != null && text.indexOf('[') < 0 ? null : resolveVarsFor(source, preResolvedVars);
        if (c != null) {
            for (String[] data : c) {
                if (data != null) {
                    if (data[1] != null) {
                        if (Log.isDebugging()) {
                            Log.Debug(VariablesHandler.class, source + ": replacing key: " + data[0] + " with value: " + data[1]);
                        }
                        //the same regex as before, compiled once; replaced only where it occurs
                        java.util.regex.Matcher m = pattern(data[0]).matcher(text);
                        if (m.find()) {
                            text = m.replaceAll(data[1]);
                        }
                    }
                }
            }
        }
        String sm = GlobalSettings.getProperty("org.openyabs.config.scriptsymbol", "#");
        if (text.contains(sm)) {
            text = source.evaluateAll(text);
        }

        return text;
    }

    public static synchronized String parseNoScript(String text, DatabaseObject source) {
        //every variable is written [NAME]: a text without "[" stays as it is
        if (text != null && text.indexOf('[') < 0) {
            return text;
        }
        List<String[]> c = resolveVarsFor(source, Collections.EMPTY_MAP);
        if (c != null) {
            for (String[] data : c) {
                if (data != null) {
                    if (data[1] != null) {
                        if (Log.isDebugging()) {
                            Log.Debug(VariablesHandler.class, source + ": replacing key: " + data[0] + " with value: " + data[1]);
                        }
                        //text = text.replace(data[0], data[1]);
                        //the same regex as before, compiled once; replaced only where it occurs
                        java.util.regex.Matcher m = pattern(data[0]).matcher(text);
                        if (m.find()) {
                            text = m.replaceAll(data[1]);
                        }
                    }
                }
            }
        }
        return text;
    }

    /**
     * the compiled patterns of the variables (by name)
     */
    private static final java.util.Map<String, java.util.regex.Pattern> VAR_PATTERNS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * @param name e.g. [YEAR]
     * @return "(?i)" and the name with [ ] escaped (as before), compiled once
     */
    private static java.util.regex.Pattern pattern(String name) {
        java.util.regex.Pattern p = VAR_PATTERNS.get(name);
        if (p == null) {
            p = java.util.regex.Pattern.compile("(?i)" + name.replace("[", "\\[").replace("]", "\\]"));
            VAR_PATTERNS.put(name, p);
        }
        return p;
    }
}
