package jmri.jmrit.beantable.beanedit;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.swing.AbstractAction;
import javax.swing.JComboBox;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.NamedBean.DisplayOptions;
import jmri.Path;
import jmri.Sensor;
import jmri.TrackPosition;
import jmri.UserPreferencesManager;
import jmri.jmrit.beantable.BlockTableAction;
import jmri.swing.NamedBeanComboBox;

/**
 * Edits where a sensor that sees a train at one point is on the track: the
 * Block it is in, the neighbouring Block (or end of the track) its distance is
 * measured from, and the distance, in the units chosen for Block lengths.
 * Kept as the sensor's {@link TrackPosition}, saved with it in the panel file.
 * Simulated trains set such a sensor while a train is over its point; a
 * Block's own occupancy sensor needs none.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class SensorTrackPositionEditAction extends BeanEditAction<Sensor> {

    @Override
    public String helpTarget() {
        return "package.jmri.jmrit.beantable.SensorAddEdit";
    } // NOI18N

    @Override
    public Sensor getByUserName(String name) {
        return InstanceManager.sensorManagerInstance().getByUserName(name);
    }

    private final boolean metric = InstanceManager.getDefault(UserPreferencesManager.class)
            .getSimplePreferenceState(BlockTableAction.BLOCK_METRIC_PREF);
    final NamedBeanComboBox<Block> block = new NamedBeanComboBox<>(InstanceManager.getDefault(BlockManager.class),
            null, DisplayOptions.DISPLAYNAME);
    final JComboBox<String> from = new JComboBox<>();
    final JSpinner distance = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 100000.0, 0.01));
    /** The Blocks offered in {@link #from}, in order; null for the end of the track. */
    private final List<Block> fromBlocks = new ArrayList<>();
    /** The Block whose neighbours {@link #from} offers. */
    private Block filledFor = null;

    @Override
    protected void initPanels() {
    }

    @Override
    public void setBean(Sensor bean) {
        super.setBean(bean);
        resetItems(null);
    }

    /**
     * The tab.
     *
     * @param panel a panel to add to, or null for a tab of its own
     * @return the panel
     */
    public BeanItemPanel sensorTrackPosition(@CheckForNull BeanItemPanel panel) {
        BeanItemPanel p = panel;
        if (p == null) {
            p = new BeanItemPanel();
            p.setName(Bundle.getMessage("SensorTrackPosition"));
        }
        block.setAllowNull(true);
        block.setName("SensorTrackPositionBlock"); // NOI18N
        from.setName("SensorTrackPositionFrom"); // NOI18N
        distance.setName("SensorTrackPositionDistance"); // NOI18N
        distance.setEditor(new JSpinner.NumberEditor(distance, "###0.00"));
        // The Block list re-selects its Block whenever it sorts itself again,
        // so only a different Block refills the choice of where to measure from.
        block.addActionListener(e -> {
            if (block.getSelectedItem() != filledFor) {
                fillFrom(null);
            }
        });
        p.addItem(new BeanEditItem(null, null, Bundle.getMessage("SensorTrackPositionText")));
        p.addItem(new BeanEditItem(block, Bundle.getMessage("SensorTrackPositionBlock"),
                Bundle.getMessage("SensorTrackPositionBlockText")));
        p.addItem(new BeanEditItem(from, Bundle.getMessage("SensorTrackPositionFrom"),
                Bundle.getMessage("SensorTrackPositionFromText")));
        p.addItem(new BeanEditItem(distance, Bundle.getMessage("SensorTrackPositionDistance",
                Bundle.getMessage(metric ? "SensorTrackPositionCm" : "SensorTrackPositionInches")),
                Bundle.getMessage("SensorTrackPositionDistanceText")));
        p.setSaveItem(new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                saveItems(e);
            }
        });
        p.setResetItem(new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                resetItems(e);
            }
        });
        return p;
    }

    /** Offer the chosen Block's neighbours and the end of the track, choosing the one given. */
    private void fillFrom(@CheckForNull Block chosen) {
        from.removeAllItems();
        fromBlocks.clear();
        Block b = block.getSelectedItem();
        filledFor = b;
        if (b != null) {
            for (Path path : b.getPaths()) {
                Block n = path.getBlock();
                if (n != null && n != b && !fromBlocks.contains(n)) {
                    fromBlocks.add(n);
                    from.addItem(n.getDisplayName());
                }
            }
        }
        if (chosen != null && !fromBlocks.contains(chosen)) {
            fromBlocks.add(chosen); // kept, though the Blocks are no longer joined by a path
            from.addItem(chosen.getDisplayName());
        }
        fromBlocks.add(null);
        from.addItem(Bundle.getMessage("SensorTrackPositionEndOfTrack"));
        from.setSelectedIndex(Math.max(0, fromBlocks.indexOf(chosen)));
    }

    /**
     * Keep what the tab shows as the sensor's place on the track, or take its
     * place away when no Block is chosen.
     *
     * @param e the event, not used
     */
    protected void saveItems(@CheckForNull ActionEvent e) {
        if (bean == null) {
            return;
        }
        Block b = block.getSelectedItem();
        if (b == null) {
            TrackPosition.clearOn(bean);
            return;
        }
        int i = from.getSelectedIndex();
        Block f = (i >= 0 && i < fromBlocks.size()) ? fromBlocks.get(i) : null;
        double value = ((Number) distance.getValue()).doubleValue();
        new TrackPosition(b, f, metric ? value * 10.0 : value * 25.4).setOn(bean);
    }

    /**
     * Show the sensor's place on the track.
     *
     * @param e the event, not used
     */
    protected void resetItems(@CheckForNull ActionEvent e) {
        TrackPosition p = (bean == null) ? null : TrackPosition.of(bean).orElse(null);
        block.setSelectedItem(p == null ? null : p.getBlock());
        fillFrom(p == null ? null : p.getFrom());
        double mm = (p == null) ? 0.0 : p.getMm();
        distance.setValue(metric ? mm / 10.0 : mm / 25.4);
        block.setEnabled(bean != null);
        from.setEnabled(bean != null);
        distance.setEnabled(bean != null);
    }
}
