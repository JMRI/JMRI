package jmri.jmrit.logixng.actions.swing;

import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.*;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.actions.ActionTrainTracking;
import jmri.jmrit.logixng.actions.ActionTrainTracking.Operation;
import jmri.jmrit.logixng.swing.SwingConfiguratorInterface;
import jmri.jmrit.logixng.util.swing.*;


/**
 * Configures an ActionTrainTracking object with a Swing JPanel.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ActionTrainTrackingSwing extends AbstractDigitalActionSwing {

    private LogixNG_SelectNamedBeanSwing<Block> _selectNamedBeanSwing;
    private LogixNG_SelectEnumSwing<Operation> _selectOperationSwing;
    private LogixNG_SelectStringSwing _selectTrainNameSwing;


    public ActionTrainTrackingSwing() {
    }

    public ActionTrainTrackingSwing(JDialog dialog) {
        super.setJDialog(dialog);
    }

    @Override
    protected void createPanel(@CheckForNull Base object, @Nonnull JPanel buttonPanel) {
        ActionTrainTracking action = (ActionTrainTracking)object;

        _selectNamedBeanSwing = new LogixNG_SelectNamedBeanSwing<>(
                InstanceManager.getDefault(BlockManager.class), getJDialog(), this);

        _selectOperationSwing = new LogixNG_SelectEnumSwing<>(getJDialog(), this);

        _selectTrainNameSwing = new LogixNG_SelectStringSwing(getJDialog(), this);

        panel = new JPanel();

        JPanel tabbedPaneNamedBean;
        JPanel tabbedPaneOperation;
        JPanel tabbedPaneTrainName;

        if (action != null) {
            tabbedPaneNamedBean = _selectNamedBeanSwing.createPanel(action.getSelectNamedBean());
            tabbedPaneOperation = _selectOperationSwing.createPanel(action.getSelectEnum(), Operation.values());
            tabbedPaneTrainName = _selectTrainNameSwing.createPanel(action.getSelectTrainName());
        } else {
            tabbedPaneNamedBean = _selectNamedBeanSwing.createPanel(null);
            tabbedPaneOperation = _selectOperationSwing.createPanel(null, Operation.values());
            tabbedPaneTrainName = _selectTrainNameSwing.createPanel(null);
        }

        _selectOperationSwing.addAddressingListener((evt) -> { setDataPanelState(); });
        _selectOperationSwing.addEnumListener((evt) -> { setDataPanelState(); });

        setDataPanelState();

        JComponent[] components = new JComponent[]{
            tabbedPaneNamedBean,
            tabbedPaneOperation,
            tabbedPaneTrainName};

        List<JComponent> componentList = SwingConfiguratorInterface.parseMessage(
                Bundle.getMessage("ActionTrainTracking_Components"), components);

        for (JComponent c : componentList) panel.add(c);
    }

    private void setDataPanelState() {
        boolean newState = _selectOperationSwing
                .isEnumSelectedOrIndirectAddressing(Operation.TrainIsHere);
        _selectTrainNameSwing.setEnabled(newState);
    }

    /** {@inheritDoc} */
    @Override
    public boolean validate(@Nonnull List<String> errorMessages) {

        ActionTrainTracking action = new ActionTrainTracking("IQDA2", null);
        _selectNamedBeanSwing.validate(action.getSelectNamedBean(), errorMessages);
        _selectOperationSwing.validate(action.getSelectEnum(), errorMessages);
        _selectTrainNameSwing.validate(action.getSelectTrainName(), errorMessages);

        return errorMessages.isEmpty();
    }

    /** {@inheritDoc} */
    @Override
    public MaleSocket createNewObject(@Nonnull String systemName, @CheckForNull String userName) {
        ActionTrainTracking action = new ActionTrainTracking(systemName, userName);
        updateObject(action);
        return InstanceManager.getDefault(DigitalActionManager.class).registerAction(action);
    }

    /** {@inheritDoc} */
    @Override
    public void updateObject(@Nonnull Base object) {
        if (! (object instanceof ActionTrainTracking)) {
            throw new IllegalArgumentException("object must be an ActionTrainTracking but is a: "+object.getClass().getName());
        }
        ActionTrainTracking action = (ActionTrainTracking) object;

        _selectNamedBeanSwing.updateObject(action.getSelectNamedBean());
        _selectOperationSwing.updateObject(action.getSelectEnum());
        _selectTrainNameSwing.updateObject(action.getSelectTrainName());
    }

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return Bundle.getMessage("ActionTrainTracking_Short");
    }

    @Override
    public void dispose() {
        _selectNamedBeanSwing.dispose();
        _selectOperationSwing.dispose();
        _selectTrainNameSwing.dispose();
    }

}
