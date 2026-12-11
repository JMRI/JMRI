package jmri.jmrit.logixng.actions;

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
import jmri.jmrit.logixng.DigitalActionManager;
import jmri.jmrit.logixng.FemaleSocket;
import jmri.jmrit.logixng.LogixNG_Category;
import jmri.jmrit.logixng.util.LogixNG_SelectEnum;
import jmri.jmrit.logixng.util.LogixNG_SelectNamedBean;
import jmri.jmrit.logixng.util.LogixNG_SelectString;
import jmri.jmrit.logixng.util.parser.ParserException;
import jmri.jmrit.trainrecord.TrainCorrections;
import jmri.util.ThreadingUtil;

/**
 * This action corrects what train tracking knows of a Block:
 * <ul>
 *   <li>The train named is here</li>
 *   <li>Confirm the trains recorded here</li>
 *   <li>No train is here</li>
 *   <li>Don't trust the Block's detector</li>
 *   <li>Trust the Block's detector again</li>
 * </ul>
 * It changes only train tracking's records, nothing on the layout, and
 * nothing in Dispatcher or Warrants.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class ActionTrainTracking extends AbstractDigitalAction {

    private final LogixNG_SelectNamedBean<Block> _selectNamedBean =
            new LogixNG_SelectNamedBean<>(this, Block.class, InstanceManager.getDefault(BlockManager.class));

    private final LogixNG_SelectEnum<Operation> _selectEnum =
            new LogixNG_SelectEnum<>(this, Operation.values(), Operation.TrainIsHere);

    private final LogixNG_SelectString _selectTrainName = new LogixNG_SelectString(this);

    public ActionTrainTracking(String sys, String user) throws BadUserNameException, BadSystemNameException {
        super(sys, user);
    }

    @Override
    public Base getDeepCopy(Map<String, String> systemNames, Map<String, String> userNames) throws ParserException {
        DigitalActionManager manager = InstanceManager.getDefault(DigitalActionManager.class);
        String sysName = systemNames.get(getSystemName());
        String userName = userNames.get(getSystemName());
        if (sysName == null) {
            sysName = manager.getAutoSystemName();
        }
        ActionTrainTracking copy = new ActionTrainTracking(sysName, userName);
        copy.setComment(getComment());
        _selectNamedBean.copy(copy._selectNamedBean);
        _selectEnum.copy(copy._selectEnum);
        _selectTrainName.copy(copy._selectTrainName);
        return manager.registerAction(copy);
    }

    public LogixNG_SelectNamedBean<Block> getSelectNamedBean() {
        return _selectNamedBean;
    }

    public LogixNG_SelectEnum<Operation> getSelectEnum() {
        return _selectEnum;
    }

    public LogixNG_SelectString getSelectTrainName() {
        return _selectTrainName;
    }

    /** {@inheritDoc} */
    @Override
    public LogixNG_Category getCategory() {
        return LogixNG_Category.ITEM;
    }

    /** {@inheritDoc} */
    @Override
    public void execute() throws JmriException {
        ConditionalNG conditionalNG = getConditionalNG();
        Block block = _selectNamedBean.evaluateNamedBean(conditionalNG);
        if (block == null) {
            return;
        }
        Operation operation = _selectEnum.evaluateEnum(conditionalNG);
        String name = operation == Operation.TrainIsHere ? _selectTrainName.evaluateValue(conditionalNG) : null;
        ThreadingUtil.runOnLayoutWithJmriException(() -> {
            TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
            switch (operation) {
                case TrainIsHere:
                    TrainRecord r = name == null ? null : manager.getByName(name);
                    if (r == null) {
                        throw new JmriException(Bundle.getMessage("ActionTrainTracking_ErrorNoTrain", name));
                    }
                    TrainCorrections.trainIsHere(r, block);
                    break;
                case Confirm:
                    for (TrainRecord t : manager.getRecordsIn(block)) {
                        TrainCorrections.confirm(t);
                    }
                    break;
                case BlockIsEmpty:
                    TrainCorrections.blockIsEmpty(block);
                    break;
                case DetectorNotTrusted:
                    manager.setUntrusted(block, true);
                    break;
                case DetectorTrusted:
                    manager.setUntrusted(block, false);
                    break;
                default:
                    throw new IllegalArgumentException("invalid operation: " + operation.name());
            }
        });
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
        return Bundle.getMessage(locale, "ActionTrainTracking_Short");
    }

    @Override
    public String getLongDescription(Locale locale) {
        String namedBean = _selectNamedBean.getDescription(locale);
        if (_selectEnum.isDirectAddressing() && _selectEnum.getEnum() == Operation.TrainIsHere) {
            return Bundle.getMessage(locale, "ActionTrainTracking_Long_Train", namedBean,
                    _selectTrainName.getDescription(locale));
        }
        return Bundle.getMessage(locale, "ActionTrainTracking_Long", namedBean, _selectEnum.getDescription(locale));
    }

    /** {@inheritDoc} */
    @Override
    public void setup() {
        // Do nothing
    }

    /** {@inheritDoc} */
    @Override
    public void disposeMe() {
    }

    public enum Operation {
        TrainIsHere(Bundle.getMessage("ActionTrainTracking_TrainIsHere")),
        Confirm(Bundle.getMessage("ActionTrainTracking_Confirm")),
        BlockIsEmpty(Bundle.getMessage("ActionTrainTracking_BlockIsEmpty")),
        DetectorNotTrusted(Bundle.getMessage("ActionTrainTracking_DetectorNotTrusted")),
        DetectorTrusted(Bundle.getMessage("ActionTrainTracking_DetectorTrusted"));

        private final String _text;

        private Operation(String text) {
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
        _selectNamedBean.getUsageDetail(level, bean, report, cdl, this, LogixNG_SelectNamedBean.Type.Action);
    }
}
