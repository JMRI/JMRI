package jmri.jmrit.logixng.expressions.swing;

import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.*;

import jmri.*;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.expressions.ExpressionTrainTracking;
import jmri.jmrit.logixng.expressions.ExpressionTrainTracking.TrainTrackingState;
import jmri.jmrit.logixng.swing.SwingConfiguratorInterface;
import jmri.jmrit.logixng.util.swing.LogixNG_SelectNamedBeanSwing;
import jmri.jmrit.logixng.util.swing.LogixNG_SelectEnumSwing;
import jmri.jmrit.logixng.util.swing.LogixNG_SelectStringSwing;
import jmri.util.swing.JComboBoxUtil;

/**
 * Configures an ExpressionTrainTracking object with a Swing JPanel.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ExpressionTrainTrackingSwing extends AbstractDigitalExpressionSwing {

    private LogixNG_SelectNamedBeanSwing<Block> _selectNamedBeanSwing;
    private LogixNG_SelectEnumSwing<TrainTrackingState> _selectStateSwing;
    private LogixNG_SelectStringSwing _selectTrainNameSwing;

    private JComboBox<Is_IsNot_Enum> _is_IsNot_ComboBox;


    @Override
    protected void createPanel(@CheckForNull Base object, @Nonnull JPanel buttonPanel) {
        ExpressionTrainTracking expression = (ExpressionTrainTracking)object;

        panel = new JPanel();

        _selectNamedBeanSwing = new LogixNG_SelectNamedBeanSwing<>(
                InstanceManager.getDefault(BlockManager.class), getJDialog(), this);

        _selectStateSwing = new LogixNG_SelectEnumSwing<>(getJDialog(), this);

        _selectTrainNameSwing = new LogixNG_SelectStringSwing(getJDialog(), this);

        JPanel tabbedPaneNamedBean;
        JPanel tabbedPaneState;
        JPanel tabbedPaneTrainName;

        if (expression != null) {
            tabbedPaneNamedBean = _selectNamedBeanSwing.createPanel(expression.getSelectNamedBean());
            tabbedPaneState = _selectStateSwing.createPanel(expression.getSelectEnum(), TrainTrackingState.values());
            tabbedPaneTrainName = _selectTrainNameSwing.createPanel(expression.getSelectTrainName());
        } else {
            tabbedPaneNamedBean = _selectNamedBeanSwing.createPanel(null);
            tabbedPaneState = _selectStateSwing.createPanel(null, TrainTrackingState.values());
            tabbedPaneTrainName = _selectTrainNameSwing.createPanel(null);
        }

        _is_IsNot_ComboBox = new JComboBox<>();
        for (Is_IsNot_Enum e : Is_IsNot_Enum.values()) {
            _is_IsNot_ComboBox.addItem(e);
        }
        JComboBoxUtil.setupComboBoxMaxRows(_is_IsNot_ComboBox);

        _selectStateSwing.addAddressingListener(e -> { setDataPanelState(); });
        _selectStateSwing.addEnumListener(e -> { setDataPanelState(); });

        setDataPanelState();

        if (expression != null) {
            _is_IsNot_ComboBox.setSelectedItem(expression.get_Is_IsNot());
        }

        JComponent[] components = new JComponent[]{
            tabbedPaneNamedBean,
            _is_IsNot_ComboBox,
            tabbedPaneState,
            tabbedPaneTrainName};

        List<JComponent> componentList = SwingConfiguratorInterface.parseMessage(
                Bundle.getMessage("ExpressionTrainTracking_Components"), components);

        for (JComponent c : componentList) panel.add(c);
    }

    private void setDataPanelState() {
        boolean newState = (_selectStateSwing.getAddressing() != NamedBeanAddressing.Direct)
                || (_selectStateSwing.getEnum() == TrainTrackingState.HasTheTrain);
        _selectTrainNameSwing.setEnabled(newState);
    }

    /** {@inheritDoc} */
    @Override
    public boolean validate(@Nonnull List<String> errorMessages) {
        ExpressionTrainTracking expression = new ExpressionTrainTracking("IQDE1", null);
        _selectNamedBeanSwing.validate(expression.getSelectNamedBean(), errorMessages);
        _selectStateSwing.validate(expression.getSelectEnum(), errorMessages);
        _selectTrainNameSwing.validate(expression.getSelectTrainName(), errorMessages);
        return errorMessages.isEmpty();
    }

    /** {@inheritDoc} */
    @Override
    public String getAutoSystemName() {
        return InstanceManager.getDefault(DigitalExpressionManager.class).getAutoSystemName();
    }

    /** {@inheritDoc} */
    @Override
    public MaleSocket createNewObject(@Nonnull String systemName, @CheckForNull String userName) {
        ExpressionTrainTracking expression = new ExpressionTrainTracking(systemName, userName);
        updateObject(expression);
        return InstanceManager.getDefault(DigitalExpressionManager.class).registerExpression(expression);
    }

    /** {@inheritDoc} */
    @Override
    public void updateObject(@Nonnull Base object) {
        if (! (object instanceof ExpressionTrainTracking)) {
            throw new IllegalArgumentException("object must be an ExpressionTrainTracking but is a: "+object.getClass().getName());
        }

        ExpressionTrainTracking expression = (ExpressionTrainTracking) object;

        _selectNamedBeanSwing.updateObject(expression.getSelectNamedBean());
        _selectStateSwing.updateObject(expression.getSelectEnum());
        _selectTrainNameSwing.updateObject(expression.getSelectTrainName());

        expression.set_Is_IsNot((Is_IsNot_Enum)_is_IsNot_ComboBox.getSelectedItem());
    }

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return Bundle.getMessage("TrainTracking_Short");
    }

    @Override
    public void dispose() {
        _selectNamedBeanSwing.dispose();
        _selectStateSwing.dispose();
        _selectTrainNameSwing.dispose();
    }

}
