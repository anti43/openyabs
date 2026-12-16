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
package org.openyabs.demodaten;

import javax.swing.SwingWorker;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;
import mpv5.ui.dialogs.Popup;

/**
 * Demo data: one command creates customers, products with images, invoices
 * (one customer with e-invoice delivery), an offer, expenses and a mail
 * template, to try YaBS or to show it (screenshots, videos, training).
 */
public final class DemoDataPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.demodaten";
    static final String I18N_EN = "/org/openyabs/demodaten/i18n/messages_en.properties";
    static final String I18N_DE = "/org/openyabs/demodaten/i18n/messages_de.properties";

    private ExtensionContext ctx;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "Demodaten";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Legt Beispielkunden, Artikel mit Produktbildern, Rechnungen (mit E-Rechnungsversand), ein Angebot, Ausgaben und eine Mailvorlage an.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "OpenYaBS Community";
    }

    @Override
    public String minYabsVersion() {
        return "2.0.10";
    }

    @Override
    public String license() {
        return GPL_3;
    }

    @Override
    public void start(final ExtensionContext yabs) throws Exception {
        this.ctx = yabs;
        ClassLoader cl = DemoDataPlugin.class.getClassLoader();
        yabs.addTranslationBundle("en", I18N_EN, cl);
        yabs.addTranslationBundle("de", I18N_DE, cl);
        yabs.addCommand(yabs.tr("cmd.create.title"), yabs.tr("cmd.create.desc"), this::createInteractive);
    }

    private boolean german() {
        String l = ctx.language();
        return l != null && l.toLowerCase().startsWith("de");
    }

    private void createInteractive() {
        String question = DemoData.exists() ? ctx.tr("ask.again") : ctx.tr("ask.create");
        if (!Popup.Y_N_dialog(question)) {
            return;
        }
        final boolean de = german();
        new SwingWorker<DemoData.Result, Void>() {
            @Override
            protected DemoData.Result doInBackground() throws Exception {
                return new DemoData(de).create();
            }

            @Override
            protected void done() {
                try {
                    DemoData.Result r = get();
                    ctx.notify(ctx.tr("done", r.contacts.size(), r.products.size(), r.invoices.size(), r.expenses));
                    if (r.mainInvoice() != null) {
                        mpv5.YabsViewProxy.instance().addOrShowTab(r.mainInvoice());
                    }
                } catch (Exception e) {
                    Log.Debug(DemoDataPlugin.class, e);
                    Popup.error(e);
                }
            }
        }.execute();
    }
}
