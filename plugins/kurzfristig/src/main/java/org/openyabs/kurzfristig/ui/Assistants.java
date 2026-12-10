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
package org.openyabs.kurzfristig.ui;

import java.awt.Component;
import mpv5.plugin.api.ExtensionContext;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Entry points of the assistants for the plugin commands.
 */
public final class Assistants {

    private Assistants() {
    }

    private static Component parent() {
        java.awt.Window w = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        return w;
    }

    public static void onboarding(ExtensionContext ctx, ShortTermService svc) {
        OnboardingWizard.open(parent(), ctx, svc, null);
    }

    public static void payroll(ExtensionContext ctx, ShortTermService svc) {
        PayrollWizard.open(parent(), ctx, svc, null, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
    }

    public static void monthEnd(ExtensionContext ctx, ShortTermService svc) {
        MonthEndWizard.open(parent(), ctx, svc, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
    }

    public static void yearEnd(ExtensionContext ctx, ShortTermService svc) {
        YearEndWizard.open(parent(), ctx, svc, YearEndWizard.defaultYear());
    }

    public static void employee(ExtensionContext ctx, ShortTermService svc, Employee e) {
        Workbench.editEmployee(parent(), svc, e);
    }
}
