package jmri.jmrit.logixng.expressions;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.NamedBeanUsageReport;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.logixng.Base;
import jmri.jmrit.logixng.ConditionalNG;
import jmri.jmrit.logixng.DigitalExpressionManager;
import jmri.jmrit.logixng.FemaleSocket;
import jmri.jmrit.logixng.Is_IsNot_Enum;
import jmri.jmrit.logixng.LogixNG_Category;
import jmri.jmrit.logixng.util.LogixNG_SelectEnum;
import jmri.jmrit.logixng.util.LogixNG_SelectNamedBean;
import jmri.jmrit.logixng.util.LogixNG_SelectString;
import jmri.jmrit.logixng.util.parser.ParserException;

/**
 * This expression evaluates what train tracking knows of a Block:
 * <ul>
 *   <li>Is [not] holding a train</li>
 *   <li>Is [not] holding the train named</li>
 *   <li>Is [not] holding a train that needs checking (not confirmed)</li>
 *   <li>Is [not] occupied by no train train tracking knows</li>
 *   <li>Is [not] a Block whose detector isn't trusted</li>
 * </ul>
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ExpressionTrainTracking extends AbstractDigitalExpression implements PropertyChangeListener {

    private final LogixNG_SelectNamedBean<Block> _selectNamedBean =
            new LogixNG_SelectNamedBean<>(this, Block.class, InstanceManager.getDefault(BlockManager.class));

    private Is_IsNot_Enum _is_IsNot = Is_IsNot_Enum.Is;

    private final LogixNG_SelectEnum<TrainTrackingState> _selectEnum =
            new LogixNG_SelectEnum<>(this, TrainTrackingState.values(), TrainTrackingState.HasTrain);

    private final LogixNG_SelectString _selectTrainName = new LogixNG_SelectString(this);

    private TrainRecordManager _manager = null;

    public ExpressionTrainTracking(String sys, String user) throws BadUserNameException, BadSystemNameException {
        super(sys, user);
    }

    @Override
    public Base getDeepCopy(Map<String, String> systemNames, Map<String, String> userNames) throws ParserException {
        DigitalExpressionManager manager = InstanceManager.getDefault(DigitalExpressionManager.class);
        String sysName = systemNames.get(getSystemName());
        String userName = userNames.get(getSystemName());
        if (sysName == null) {
            sysName = manager.getAutoSystemName();
        }
        ExpressionTrainTracking copy = new ExpressionTrainTracking(sysName, userName);
        copy.setComment(getComment());
        _selectNamedBean.copy(copy._selectNamedBean);
        _selectEnum.copy(copy._selectEnum);
        _selectTrainName.copy(copy._selectTrainName);
        copy.set_Is_IsNot(_is_IsNot);
        return manager.registerExpression(copy);
    }

    public LogixNG_SelectNamedBean<Block> getSelectNamedBean() {
        return _selectNamedBean;
    }

    public LogixNG_SelectEnum<TrainTrackingState> getSelectEnum() {
        return _selectEnum;
    }

    public LogixNG_SelectString getSelectTrainName() {
        return _selectTrainName;
    }

    public void set_Is_IsNot(Is_IsNot_Enum is_IsNot) {
        _is_IsNot = is_IsNot;
    }

    public Is_IsNot_Enum get_Is_IsNot() {
        return _is_IsNot;
    }

    /** {@inheritDoc} */
    @Override
    public LogixNG_Category getCategory() {
        return LogixNG_Category.ITEM;
    }

    /** {@inheritDoc} */
    @Override
    public boolean evaluate() throws JmriException {
        ConditionalNG conditionalNG = getConditionalNG();
        Block block = _selectNamedBean.evaluateNamedBean(conditionalNG);
        if (block == null) {
            return false;
        }
        TrainTrackingState state = _selectEnum.evaluateEnum(conditionalNG);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        List<TrainRecord> records = manager.getRecordsIn(block);
        boolean result;
        switch (state) {
            case HasTrain:
                result = !records.isEmpty();
                break;
            case HasTheTrain:
                String name = _selectTrainName.evaluateValue(conditionalNG);
                result = records.stream().anyMatch(r -> r.getName().equals(name));
                break;
            case HasTrainToCheck:
                result = records.stream().anyMatch(r -> r.getConfidence() != TrainRecord.Confidence.CONFIRMED);
                break;
            case OccupiedByNoTrain:
                result = manager.getUnexplained().contains(block);
                break;
            case DetectorNotTrusted:
                result = manager.isUntrusted(block);
                break;
            default:
                throw new IllegalArgumentException("invalid state: " + state.name());
        }
        return _is_IsNot == Is_IsNot_Enum.Is ? result : !result;
    }

    @Override
    public FemaleSocket getChild(int index) throws IllegalArgumentException, UnsupportedOperationException {
        throw new UnsupportedOperationException("Not supported.");
    }

    @Override
    public int getChildCount() {
        return 0;
    }

    @Override
    public String getShortDescription(Locale locale) {
        return Bundle.getMessage(locale, "TrainTracking_Short");
    }

    @Override
    public String getLongDescription(Locale locale) {
        String namedBean = _selectNamedBean.getDescription(locale);
        if (_selectEnum.isDirectAddressing() && _selectEnum.getEnum() == TrainTrackingState.HasTheTrain) {
            return Bundle.getMessage(locale, "TrainTracking_Long_Train", namedBean, _is_IsNot.toString(),
                    _selectTrainName.getDescription(locale));
        }
        String state = _selectEnum.isDirectAddressing()
                ? Bundle.getMessage(locale, "AddressByDirect", _selectEnum.getEnum().toString())
                : _selectEnum.getDescription(locale);
        return Bundle.getMessage(locale, "TrainTracking_Long", namedBean, _is_IsNot.toString(), state);
    }

    /** {@inheritDoc} */
    @Override
    public void setup() {
        // Do nothing
    }

    /** {@inheritDoc} */
    @Override
    public void registerListenersForThisClass() {
        if (!_listenersAreRegistered) {
            _selectNamedBean.addPropertyChangeListener(Block.PROPERTY_STATE, this);
            _manager = InstanceManager.getDefault(TrainRecordManager.class);
            _manager.addPropertyChangeListener(this);
            for (TrainRecord r : _manager.getRecords()) {
                r.addPropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, this);
                r.addPropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, this);
            }
            _listenersAreRegistered = true;
        }
    }

    /** {@inheritDoc} */
    @Override
    public void unregisterListenersForThisClass() {
        if (_listenersAreRegistered) {
            _selectNamedBean.removePropertyChangeListener(Block.PROPERTY_STATE, this);
            if (_manager != null) {
                _manager.removePropertyChangeListener(this);
                for (TrainRecord r : _manager.getRecords()) {
                    r.removePropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, this);
                    r.removePropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, this);
                }
            }
            _manager = null;
            _listenersAreRegistered = false;
        }
    }

    /** {@inheritDoc} */
    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if (TrainRecordManager.PROPERTY_RECORDS.equals(evt.getPropertyName())) {
            if (evt.getNewValue() instanceof TrainRecord) {
                TrainRecord r = (TrainRecord) evt.getNewValue();
                r.addPropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, this);
                r.addPropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, this);
            }
            if (evt.getOldValue() instanceof TrainRecord) {
                TrainRecord r = (TrainRecord) evt.getOldValue();
                r.removePropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, this);
                r.removePropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, this);
            }
        }
        getConditionalNG().execute();
    }

    /** {@inheritDoc} */
    @Override
    public void disposeMe() {
    }

    public enum TrainTrackingState {
        HasTrain(Bundle.getMessage("TrainTracking_HasTrain")),
        HasTheTrain(Bundle.getMessage("TrainTracking_HasTheTrain")),
        HasTrainToCheck(Bundle.getMessage("TrainTracking_HasTrainToCheck")),
        OccupiedByNoTrain(Bundle.getMessage("TrainTracking_OccupiedByNoTrain")),
        DetectorNotTrusted(Bundle.getMessage("TrainTracking_DetectorNotTrusted"));

        private final String _text;

        private TrainTrackingState(String text) {
            this._text = text;
        }

        @Override
        public String toString() {
            return _text;
        }
    }

    /** {@inheritDoc} */
    @Override
    public void getUsageDetail(int level, NamedBean bean, List<NamedBeanUsageReport> report, NamedBean cdl) {
        _selectNamedBean.getUsageDetail(level, bean, report, cdl, this, LogixNG_SelectNamedBean.Type.Expression);
    }
}
