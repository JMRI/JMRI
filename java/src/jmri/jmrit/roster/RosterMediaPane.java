package jmri.jmrit.roster;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Vector;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;

import jmri.BooleanPermission;
import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.PermissionsProgrammer;
import jmri.util.gui.GuiLafPreferencesManager;
import jmri.util.swing.EditableResizableImagePanel;
import jmri.util.swing.MultiLineCellEditor;
import jmri.util.swing.MultiLineCellRenderer;
import jmri.util.swing.ResizableRowDataModel;

/**
 * A media pane for roster configuration tool. It contains:<ul>
 * <li>a selector for roster image (a large image for throttle
 * background...)</li>
 * <li>a selector for roster icon (a small image for list displays...)</li>
 * <li>a selector for roster URL (link to wikipedia page about
 * prototype...)</li>
 * <li>a table displaying user attributes for that locomotive</li>
 * </ul>
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Lionel Jeanson Copyright (C) 2009
 * @author Randall Wood Copyright (C) 2014
 */
public class RosterMediaPane extends JPanel {

    JLabel _imageFPlabel = new JLabel();
    EditableResizableImagePanel _imageFilePath;
    JLabel _iconFPlabel = new JLabel();
    EditableResizableImagePanel _iconFilePath;
    JLabel _URLlabel = new JLabel();
    JTextField _URL = new JTextField(30);
    RosterAttributesTableModel rosterAttributesModel;

    private static final PermissionManager permissionManager = InstanceManager.getDefault(PermissionManager.class);

    /**
     * This constructor allows the panel to be used in visual bean editors, but
     * should not be used in code.
     */
    public RosterMediaPane() {
        super();
    }

    public RosterMediaPane(RosterEntry r) {
        super();
        _imageFilePath = new EditableResizableImagePanel(r.getImagePath(), 320, 240);
        _imageFilePath.setDropFolder(Roster.getDefault().getRosterFilesLocation());
        _imageFilePath.setToolTipText(Bundle.getMessage("MediaRosterImageToolTip"));
        _imageFilePath.setBorder(BorderFactory.createLineBorder(Color.blue));
        _imageFPlabel.setText(Bundle.getMessage("MediaRosterImageLabel"));

        _iconFilePath = new EditableResizableImagePanel(r.getIconPath(), 160, 120);
        _iconFilePath.setDropFolder(Roster.getDefault().getRosterFilesLocation());
        _iconFilePath.setToolTipText(Bundle.getMessage("MediaRosterIconToolTip"));
        _iconFilePath.setBorder(BorderFactory.createLineBorder(Color.blue));
        _iconFPlabel.setText(Bundle.getMessage("MediaRosterIconLabel"));

        _URL.setText(r.getURL());
        _URL.setToolTipText(Bundle.getMessage("MediaRosterURLToolTip"));
        _URLlabel.setText(Bundle.getMessage("MediaRosterURLLabel"));

        rosterAttributesModel = new RosterAttributesTableModel(r); //t, columnNames);
        JTable jtAttributes = new JTable(){
            // MultiLineRenderer and MultiLineCellEditor for value column
            @Override
            public TableCellRenderer getCellRenderer(int row, int column) {
                // no remapping of model vs view columns
                if (column == 1) {
                    return new MultiLineCellRenderer();
                }
                return super.getCellRenderer(row, column);
            }
            @Override
            public TableCellEditor getCellEditor(int row, int column) {
                // no remapping of model vs view columns
                if (column == 1) {
                    return new MultiLineCellEditor();
                }
                return super.getCellEditor(row, column);
            }
        };
        rosterAttributesModel.associatedTable = jtAttributes;
        jtAttributes.setModel(rosterAttributesModel);
        JScrollPane jsp = new JScrollPane(jtAttributes);
        jtAttributes.setFillsViewportHeight(true);

        JPanel mediap = new JPanel();
        GridBagLayout gbLayout = new GridBagLayout();
        GridBagConstraints gbc = new GridBagConstraints();
        Dimension textFieldDim = new Dimension(320, 20);
        Dimension imageFieldDim = new Dimension(320, 200);
        Dimension iconFieldDim = new Dimension(160, 100);
        Dimension tableDim = new Dimension(400, 200);
        mediap.setLayout(gbLayout);

        gbc.insets = new Insets(0, 8, 0, 8);
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbLayout.setConstraints(_imageFPlabel, gbc);
        mediap.add(_imageFPlabel);

        gbc.gridx = 1;
        gbc.gridy = 0;
        _imageFilePath.setMinimumSize(imageFieldDim);
        _imageFilePath.setMaximumSize(imageFieldDim);
        _imageFilePath.setPreferredSize(imageFieldDim);
        gbLayout.setConstraints(_imageFilePath, gbc);
        mediap.add(_imageFilePath);

        gbc.gridx = 0;
        gbc.gridy = 2;
        gbLayout.setConstraints(_iconFPlabel, gbc);
        mediap.add(_iconFPlabel);

        gbc.gridx = 1;
        gbc.gridy = 2;
        _iconFilePath.setMinimumSize(iconFieldDim);
        _iconFilePath.setMaximumSize(iconFieldDim);
        _iconFilePath.setPreferredSize(iconFieldDim);
        gbLayout.setConstraints(_iconFilePath, gbc);
        mediap.add(_iconFilePath);

        gbc.gridx = 0;
        gbc.gridy = 4;
        gbLayout.setConstraints(_URLlabel, gbc);
        mediap.add(_URLlabel);

        gbc.gridx = 1;
        gbc.gridy = 4;
        _URL.setMinimumSize(textFieldDim);
        _URL.setPreferredSize(textFieldDim);
        gbLayout.setConstraints(_URL, gbc);
        mediap.add(_URL);

        this.setLayout(new BorderLayout());
        add(mediap, BorderLayout.NORTH);
        add(new JLabel(Bundle.getMessage("MediaRosterAttributeTableDescription")), BorderLayout.CENTER); // some nothing in the middle
        jsp.setMinimumSize(tableDim);
        jsp.setMaximumSize(tableDim);
        jsp.setPreferredSize(tableDim);
        add(jsp, BorderLayout.SOUTH);
    }

    public boolean guiChanged(RosterEntry r) {
        if (!r.getURL().equals(_URL.getText())) {
            return true;
        }
        if ((r.getImagePath() != null && !r.getImagePath().equals(_imageFilePath.getImagePath()))
                || (r.getImagePath() == null && _imageFilePath.getImagePath() != null)) {
            return true;
        }
        if ((r.getIconPath() != null && !r.getIconPath().equals(_iconFilePath.getImagePath()))
                || (r.getIconPath() == null && _iconFilePath.getImagePath() != null)) {
            return true;
        }
        return rosterAttributesModel.wasModified();
    }

    public void update(RosterEntry r) {
        r.setURL(_URL.getText());
        r.setImagePath(_imageFilePath.getImagePath());
        r.setIconPath(_iconFilePath.getImagePath());
        rosterAttributesModel.updateModel(r);
    }

    public void dispose() {
        if (log.isDebugEnabled()) {
            log.debug("dispose");
        }
        if (_imageFilePath != null) {
            _imageFilePath.removeDnd();
        }
        if (_iconFilePath != null) {
            _iconFilePath.removeDnd();
        }
    }

    private static class RosterAttributesTableModel extends AbstractTableModel implements ResizableRowDataModel, PropertyChangeListener {

        Vector<KeyValueModel> attributes;
        String[] titles;
        boolean wasModified;
        boolean isUpdatingModel = false;
        JTable associatedTable;
        private static final String EMPTY_FIELD = "...";

        private static class KeyValueModel {
            public String key, value;

            public KeyValueModel(String k, String v) {
                key = k;
                value = v;
            }            
        }

        public RosterAttributesTableModel(RosterEntry r) {
            setModel(r);
            titles = new String[2];
            titles[0] = Bundle.getMessage("MediaRosterAttributeName");
            titles[1] = Bundle.getMessage("MediaRosterAttributeValue");
        }

        public void setModel(RosterEntry r) {
            attributes = new Vector<>(r.getAttributes().size());
            for (String key : r.getAttributes()) {
                attributes.add(new KeyValueModel(key, r.getAttribute(key)));
            }
            wasModified = false;
            r.addPropertyChangeListener(this);
        }

        @Override
        public void propertyChange(PropertyChangeEvent evt) {
            if (isUpdatingModel) {
                return;
            }
            if (evt.getPropertyName().startsWith(RosterEntry.ATTRIBUTE_UPDATED) && (evt.getNewValue() instanceof String)) {
                String key = evt.getPropertyName().substring(RosterEntry.ATTRIBUTE_UPDATED.length());
                keyDelete(key);
                attributes.add(new KeyValueModel(key, (String) evt.getNewValue()));
                wasModified = true; 
            } else if (evt.getPropertyName().startsWith(RosterEntry.ATTRIBUTE_DELETED) && (evt.getOldValue() instanceof String)) {
                keyDelete((String) evt.getOldValue());
                wasModified = true; 
            }
            if (wasModified) {
                fireTableDataChanged();
            }
        }

        public void updateModel(RosterEntry r) {
            // putting an attribute tells propertyChange, which would change the list being gone through
            isUpdatingModel = true;
            try {
                for (KeyValueModel kv : attributes) {
                    if ((kv.key.length() > 0) && // only update if key value defined, will do the remove to
                            ((r.getAttribute(kv.key) == null) || (kv.value.compareTo(r.getAttribute(kv.key)) != 0))) {
                        r.putAttribute(kv.key, kv.value);
                    }
                }
                //remove undefined keys
                // not very efficient algorithm!
                r.getAttributes().removeIf(s -> !keyExist(s));
            } finally {
                isUpdatingModel = false;
            }
            wasModified = false;
        }

        private boolean keyExist(String k) {
            if (k == null) {
                return false;
            }
            for (KeyValueModel attribute : attributes) {
                if (k.compareTo(attribute.key) == 0) {
                    return true;
                }
            }
            return false;
        }

        private boolean keyDelete(String k) {
            if (k == null) {
                return false;
            }
            for (int i = 0; i < attributes.size(); i++) {
                if (k.compareTo(attributes.get(i).key) == 0) {
                    attributes.remove(i);
                    return true;
                }
            }
            return false;
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public int getRowCount() {
            return attributes.size() + 1;
        }

        @Override
        public String getColumnName(int col) {
            return titles[col];
        }

        @Override
        public Object getValueAt(int row, int col) {
            if (row < attributes.size()) {
                if (col == 0) {
                    return attributes.get(row).key;
                }
                if (col == 1) {
                    String content = attributes.get(row).value;
                    int lines = content.split("\n").length;
                    resizeRowToText(row, lines);
                    return content;
                }
            }
            return EMPTY_FIELD;
        }

        @Override
        public void resizeRowToText(int modelRow, int heightInLines) {
            if (heightInLines < 1 ) heightInLines = 1;
            int height = heightInLines * (InstanceManager.getDefault(GuiLafPreferencesManager.class).getFontSize() + 4); // same line height as in RosterTable
            if (height != associatedTable.getRowHeight(modelRow)) {
                associatedTable.setRowHeight(modelRow, height);
            }
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            KeyValueModel kv;

            if ((value == null) || (value.toString().equals(EMPTY_FIELD))) {
                return; // don't allow empty key or value
            }

            if (row < attributes.size()) // already exist?
            {
                kv = attributes.get(row);
            } else {
                kv = new KeyValueModel("", "");
            }

            if (col == 0) // update key
            //Force keys to be save as a single string with no spaces
            {
                if (!keyExist(((String) value).replaceAll("\\s", ""))) // if not exist
                {
                    kv.key = ((String) value).replaceAll("\\s", "");
                } else {
                    setValueAt(value + "-1", row, col); // else change key name
                    return;
                }
            }

            if (col == 1) // update value
            {
                kv.value = (String) value;
            }
            if (row < attributes.size()) // existing one
            {
                attributes.set(row, kv);
            } else {
                attributes.add(row, kv); // new one
            }
            if ((col == 0) && (kv.key.compareTo("") == 0)) {
                attributes.remove(row); // actually maybe remove
            }
            wasModified = true;
            fireTableCellUpdated(row, col);
        }

        @Override
        public boolean isCellEditable(int row, int col) {
            // permission to edit optional columns?
            switch (col) {
                case 0:
                    return permissionManager.hasAtLeastPermission(
                            PermissionsProgrammer.PERMISSION_ROSTER_ADD_EDIT_REMOVE_ADDITIONAL_COLUMNS,
                            BooleanPermission.BooleanValue.TRUE);
                case 1:
                    if (row >= attributes.size()) { // doesn't already exist?
                        return permissionManager.hasAtLeastPermission(
                                PermissionsProgrammer.PERMISSION_ROSTER_ADD_EDIT_REMOVE_ADDITIONAL_COLUMNS,
                                BooleanPermission.BooleanValue.TRUE);
                    }
                    return permissionManager.hasAtLeastPermission(
                            PermissionsProgrammer.PERMISSION_ROSTER_ADDED_COLUMNS,
                            BooleanPermission.BooleanValue.TRUE);
                default:
                    log.error("Unknown column: {}", col, new IllegalArgumentException("Unknown column"));
                    return false;
            }
        }

        public boolean wasModified() {
            return wasModified;
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RosterMediaPane.class);
}
