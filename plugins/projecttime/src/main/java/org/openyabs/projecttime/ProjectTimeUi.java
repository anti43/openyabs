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
package org.openyabs.projecttime;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import mpv5.db.objects.Item;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.utils.numberformat.FormatNumber;
import org.openyabs.projecttime.ProjectTimeStore.Entry;
import org.openyabs.projecttime.ProjectTimeStore.Project;
import org.openyabs.projecttime.ProjectTimeStore.UserRef;

/**
 * The tab of the project times: the projects on the left, the selected
 * project with its employees and hours on the right.
 */
final class ProjectTimeUi extends JPanel {

    private static final long serialVersionUID = 1L;
    private final ExtensionContext yabs;
    private final DefaultListModel<Project> projectModel = new DefaultListModel<Project>();
    private final JList<Project> projectList = new JList<Project>(projectModel);
    private final JCheckBox showClosed = new JCheckBox();
    private final JTextField name = new JTextField(20);
    private final JTextField order = new JTextField(8);
    private final JLabel customer = new JLabel(" ");
    private final JTextField rate = new JTextField(6);
    private final JButton close = new JButton();
    private final JPanel memberPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
    private final List<JCheckBox> memberBoxes = new ArrayList<JCheckBox>();
    private final DefaultTableModel entries;
    private final List<Entry> shown = new ArrayList<Entry>();
    private final JTable table;
    private final JComboBox<UserRef> user = new JComboBox<UserRef>();
    private final JTextField date = new JTextField(8);
    private final JTextField hours = new JTextField(4);
    private final JTextField activity = new JTextField(20);
    private final JLabel sum = new JLabel(" ");
    private List<UserRef> users = new ArrayList<UserRef>();
    private Project project;

    ProjectTimeUi(ExtensionContext yabs) {
        super(new BorderLayout());
        this.yabs = yabs;

        // left: the projects
        JPanel left = new JPanel(new BorderLayout());
        projectList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                show(projectList.getSelectedValue());
            }
        });
        left.add(new JScrollPane(projectList), BorderLayout.CENTER);
        JPanel leftButtons = new JPanel(new GridLayout(0, 1));
        JButton add = new JButton(yabs.tr("btn.new"));
        add.addActionListener(e -> newProject(null));
        JButton fromOrder = new JButton(yabs.tr("btn.fromOrder"));
        fromOrder.addActionListener(e -> {
            Item item = ProjectTimePlugin.currentItem(yabs);
            if (item != null) {
                newProject(item);
            }
        });
        showClosed.setText(yabs.tr("f.showClosed"));
        showClosed.addActionListener(e -> reload(project));
        leftButtons.add(add);
        leftButtons.add(fromOrder);
        leftButtons.add(showClosed);
        left.add(leftButtons, BorderLayout.SOUTH);

        // right: the project
        JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT));
        form.add(new JLabel(yabs.tr("f.name")));
        form.add(name);
        form.add(new JLabel(yabs.tr("f.order")));
        form.add(order);
        form.add(customer);
        form.add(new JLabel(yabs.tr("f.rate")));
        form.add(rate);
        JButton save = new JButton(yabs.tr("btn.save"));
        save.addActionListener(e -> saveProject());
        close.addActionListener(e -> toggleClosed());
        form.add(save);
        form.add(close);
        JPanel members = new JPanel(new BorderLayout());
        members.add(new JLabel(" " + yabs.tr("f.members")), BorderLayout.WEST);
        members.add(memberPanel, BorderLayout.CENTER);
        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.NORTH);
        north.add(members, BorderLayout.SOUTH);

        entries = new DefaultTableModel(new String[]{yabs.tr("c.date"), yabs.tr("c.user"), yabs.tr("c.hours"),
            yabs.tr("c.activity"), yabs.tr("c.billed")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(entries);

        JPanel entry = new JPanel(new FlowLayout(FlowLayout.LEFT));
        entry.add(new JLabel(yabs.tr("c.user")));
        entry.add(user);
        entry.add(new JLabel(yabs.tr("c.date")));
        entry.add(date);
        entry.add(new JLabel(yabs.tr("c.hours")));
        entry.add(hours);
        entry.add(new JLabel(yabs.tr("c.activity")));
        entry.add(activity);
        JButton book = new JButton(yabs.tr("btn.add"));
        book.addActionListener(e -> addEntry());
        hours.addActionListener(e -> addEntry());
        activity.addActionListener(e -> addEntry());
        JButton delete = new JButton(yabs.tr("btn.delete"));
        delete.addActionListener(e -> deleteEntry());
        entry.add(book);
        entry.add(delete);
        entry.add(sum);

        JPanel right = new JPanel(new BorderLayout());
        right.add(north, BorderLayout.NORTH);
        right.add(new JScrollPane(table), BorderLayout.CENTER);
        right.add(entry, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerLocation(260);
        add(split, BorderLayout.CENTER);

        try {
            users = ProjectTimeStore.users(ProjectTimeStore.connection());
        } catch (Exception e) {
            Log.Debug(this, e);
        }
        for (UserRef u : users) {
            JCheckBox b = new JCheckBox(u.name);
            b.putClientProperty("user", u);
            memberBoxes.add(b);
            memberPanel.add(b);
        }
        reload(null);
    }

    private void reload(Project select) {
        try {
            projectModel.clear();
            for (Project p : ProjectTimeStore.projects(ProjectTimeStore.connection(), showClosed.isSelected())) {
                projectModel.addElement(p);
                if (select != null && select.id == p.id) {
                    projectList.setSelectedValue(p, true);
                }
            }
            if (projectList.getSelectedValue() == null) {
                show(null);
            }
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void show(Project p) {
        project = p;
        boolean on = p != null;
        name.setText(on ? p.name : "");
        order.setText(on ? p.itemNumber : "");
        customer.setText(on && !p.contactName.isEmpty() ? p.contactName : " ");
        rate.setText(on ? FormatNumber.formatDezimal(p.rate) : "");
        close.setText(yabs.tr(on && p.closed ? "btn.reopen" : "btn.close"));
        close.setEnabled(on);
        user.removeAllItems();
        entries.setRowCount(0);
        shown.clear();
        sum.setText(" ");
        date.setText(LocalDate.now().toString());
        try {
            Connection conn = ProjectTimeStore.connection();
            List<Integer> members = on ? ProjectTimeStore.members(conn, p.id) : new ArrayList<Integer>();
            for (JCheckBox b : memberBoxes) {
                UserRef u = (UserRef) b.getClientProperty("user");
                b.setSelected(members.contains(u.id));
                b.setEnabled(on);
                //hours can be booked for the assigned employees (all, while none is assigned)
                if (on && (members.isEmpty() || members.contains(u.id))) {
                    user.addItem(u);
                }
            }
            if (!on) {
                return;
            }
            List<Entry> list = ProjectTimeStore.entries(conn, p.id, false);
            BigDecimal open = BigDecimal.ZERO;
            for (Entry e : list) {
                shown.add(e);
                entries.addRow(new Object[]{e.date, e.userName, FormatNumber.formatDezimal(e.hours), e.activity,
                    e.billed ? yabs.tr("yes") : ""});
                if (!e.billed) {
                    open = open.add(e.hours);
                }
            }
            sum.setText(yabs.tr("sum", FormatNumber.formatDezimal(ProjectTimeStore.sum(list)), FormatNumber.formatDezimal(open)));
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void newProject(Item item) {
        Project p = new Project();
        p.name = item == null ? yabs.tr("newProject") : (item.__getCname().trim().isEmpty() ? item.__getCnumber() : item.__getCname());
        if (item != null) {
            p.itemId = item.__getIDS();
            p.contactId = item.__getContactsids();
        }
        try {
            ProjectTimeStore.save(ProjectTimeStore.connection(), p);
            reload(p);
            name.requestFocusInWindow();
            name.selectAll();
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void saveProject() {
        if (project == null) {
            return;
        }
        try {
            Connection conn = ProjectTimeStore.connection();
            project.name = name.getText().trim().isEmpty() ? project.name : name.getText().trim();
            if (order.getText().trim().isEmpty()) {
                project.itemId = 0;
            } else {
                int[] item = ProjectTimeStore.findItem(conn, order.getText());
                if (item == null) {
                    yabs.popup(yabs.tr("err.order", order.getText()));
                    return;
                }
                project.itemId = item[0];
                project.contactId = item[1];
            }
            BigDecimal r = FormatNumber.parseDezimal(rate.getText());
            project.rate = r == null ? BigDecimal.ZERO : r;
            ProjectTimeStore.save(conn, project);
            List<Integer> members = new ArrayList<Integer>();
            for (JCheckBox b : memberBoxes) {
                if (b.isSelected()) {
                    members.add(((UserRef) b.getClientProperty("user")).id);
                }
            }
            ProjectTimeStore.setMembers(conn, project.id, members);
            reload(project);
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void toggleClosed() {
        if (project == null) {
            return;
        }
        project.closed = !project.closed;
        try {
            ProjectTimeStore.save(ProjectTimeStore.connection(), project);
            reload(project);
        } catch (Exception e) {
            yabs.error(e.getMessage());
        }
    }

    private void addEntry() {
        UserRef u = (UserRef) user.getSelectedItem();
        BigDecimal h = FormatNumber.parseDezimal(hours.getText());
        if (project == null || u == null) {
            return;
        }
        if (h == null || h.signum() <= 0) {
            yabs.popup(yabs.tr("err.hours"));
            return;
        }
        String d = date.getText().trim();
        try {
            LocalDate.parse(d);
        } catch (Exception ex) {
            yabs.popup(yabs.tr("err.date"));
            return;
        }
        Entry e = new Entry();
        e.projectId = project.id;
        e.userId = u.id;
        e.date = d;
        e.hours = h;
        e.activity = activity.getText().trim();
        try {
            ProjectTimeStore.addEntry(ProjectTimeStore.connection(), e);
            hours.setText("");
            activity.setText("");
            show(project);
            user.setSelectedItem(u);
            hours.requestFocusInWindow();
        } catch (Exception ex) {
            Log.Debug(this, ex);
            yabs.error(ex.getMessage());
        }
    }

    private void deleteEntry() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= shown.size()) {
            return;
        }
        try {
            if (!ProjectTimeStore.deleteEntry(ProjectTimeStore.connection(), shown.get(row).id)) {
                yabs.popup(yabs.tr("err.billed"));
            }
            show(project);
        } catch (Exception e) {
            yabs.error(e.getMessage());
        }
    }
}
