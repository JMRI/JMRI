package jmri.server.json.block;

import static jmri.server.json.JSON.VALUE;
import static jmri.server.json.block.JsonBlock.BLOCK;
import static jmri.server.json.block.JsonBlock.BLOCKS;
import static jmri.server.json.idtag.JsonIdTag.IDTAG;
import static jmri.server.json.reporter.JsonReporter.REPORTER;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javax.annotation.Nonnull;
import javax.servlet.http.HttpServletResponse;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.ProvidingManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonNamedBeanHttpService;
import jmri.server.json.JsonRequest;
import jmri.server.json.idtag.JsonIdTagHttpService;
import jmri.server.json.reporter.JsonReporter;
import jmri.server.json.reporter.JsonReporterHttpService;
import jmri.server.json.roster.JsonRosterHttpService;
import jmri.server.json.sensor.JsonSensor;

/**
 * @author mstevetodd Copyright 2018
 * @author Randall Wood Copyright 2018, 2019
 */
public class JsonBlockHttpService extends JsonNamedBeanHttpService<Block> {

    private final JsonIdTagHttpService idTagService = new JsonIdTagHttpService(mapper);
    private final JsonReporterHttpService reporterService = new JsonReporterHttpService(mapper);
    private final JsonRosterHttpService rosterService = new JsonRosterHttpService(mapper);

    public JsonBlockHttpService(ObjectMapper mapper) {
        super(mapper);
    }

    @Override
    public ObjectNode doGet(Block block, String name, String type, JsonRequest request) throws JsonException {
        ObjectNode root = this.getNamedBean(block, name, getType(), request);
        ObjectNode data = root.withObject(JSON.DATA);
        switch (block.getState()) {
            case Block.UNDETECTED:
            case NamedBean.UNKNOWN:
                data.put(JSON.STATE, JSON.UNKNOWN);
                break;
            default:
                data.put(JSON.STATE, block.getState());
        }
        // the train in the block, and the train it is allocated to
        data.set(VALUE, valueNode(block.getValue(), name, request));
        data.set(JsonBlock.ALLOCATED_VALUE, valueNode(block.getAllocatedValue(), name, request));
        var sens = block.getSensor();
        data.put(JsonSensor.SENSOR, sens != null ? sens.getSystemName() : null);
        var rep = block.getReporter();
        data.put(JsonReporter.REPORTER, rep != null ? rep.getSystemName() : null);
        data.put(JSON.SPEED, block.getBlockSpeed());
        data.put(JsonBlock.CURVATURE, block.getCurvature());
        data.put(JSON.DIRECTION, block.getDirection());
        data.put(JSON.LENGTH, block.getLengthMm());
        data.put(JsonBlock.PERMISSIVE, block.getPermissiveWorking());
        data.put(JsonBlock.SPEED_LIMIT, block.getSpeedLimit());
        ArrayNode array = data.putArray(JsonBlock.DENIED);
        block.getDeniedBlocks().forEach(array::add);
        return root;
    }

    /**
     * Encode a value held by a block: an idTag, reporter or roster entry as
     * its JSON object, anything else as its string form.
     *
     * @param bv      the value, or null
     * @param name    the name of the block
     * @param request the request being answered
     * @return the encoded value
     * @throws JsonException if the value can't be encoded
     */
    private JsonNode valueNode(Object bv, String name, JsonRequest request) throws JsonException {
        if (bv == null) {
            return mapper.nullNode();
        } else if (bv instanceof jmri.IdTag) {
            return idTagService.doGet((jmri.IdTag) bv, name, IDTAG, request);
        } else if (bv instanceof jmri.Reporter) {
            return reporterService.doGet((jmri.Reporter) bv, name, REPORTER, request);
        } else if (bv instanceof jmri.BasicRosterEntry) {
            return rosterService.getRosterEntry(request.locale, ((BasicRosterEntry) bv).getId(), request.id);
        }
        // send string for types not explicitly handled
        return mapper.getNodeFactory().textNode(bv.toString());
    }

    @Override
    public JsonNode doPut(String type, String name, JsonNode data, JsonRequest request) throws JsonException {
        // check before the base class creates the block
        checkValue(getManager().getNamedBean(name), data, type, request);
        return super.doPut(type, name, data, request);
    }

    @Nonnull
    @Override
    protected Block postNamedBean(Block bean, JsonNode data, String name, String type, JsonRequest request) throws JsonException {
        // check before the base class changes the user name or comment; a missing block is still a 404
        if (bean != null) {
            checkValue(bean, data, type, request);
        }
        return super.postNamedBean(bean, data, name, type, request);
    }

    private void checkValue(Block block, JsonNode data, String type, JsonRequest request) throws JsonException {
        // throws JsonException if the value is not valid
        decodeValue(data.path(JSON.VALUE), block != null ? block.getValue() : null, type, request);
    }

    @Override
    public ObjectNode doPost(Block block,String name, String type, JsonNode data, JsonRequest request)
            throws JsonException {
        if (!data.path(JSON.VALUE).isMissingNode()) {
            block.setValue(decodeValue(data.path(JSON.VALUE), block.getValue(), type, request));
        }
        int state = data.path(JSON.STATE).asInt(JSON.UNKNOWN);
        switch (state) {
            case JSON.ACTIVE:
                block.setState(Block.OCCUPIED);
                break;
            case JSON.INACTIVE:
                block.setState(Block.UNOCCUPIED);
                break;
            case JSON.UNKNOWN:
                // leave state alone in this case
                break;
            default:
                throw new JsonException(400, Bundle.getMessage(request.locale, "ErrorUnknownState", BLOCK, state),
                        request.id);
        }
        if (!data.path(JsonSensor.SENSOR).isMissingNode()) {
            JsonNode node = data.path(JsonSensor.SENSOR);
            if (node.isNull()) {
                block.setSensor(null);
            } else {
                Sensor sensor = InstanceManager.getDefault(SensorManager.class).getBySystemName(node.asText());
                if (sensor != null) {
                    block.setSensor(sensor.getSystemName());
                } else {
                    throw new JsonException(404,
                            Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JsonSensor.SENSOR,
                                    node.asText()),
                            request.id);
                }
            }
        }
        if (!data.path(JsonReporter.REPORTER).isMissingNode()) {
            JsonNode node = data.path(JsonReporter.REPORTER);
            if (node.isNull()) {
                block.setReporter(null);
            } else {
                Reporter reporter = InstanceManager.getDefault(ReporterManager.class).getBySystemName(node.asText());
                if (reporter != null) {
                    block.setReporter(reporter);
                } else {
                    throw new JsonException(404,
                            Bundle.getMessage(request.locale, JsonException.ERROR_NOT_FOUND, JsonReporter.REPORTER,
                                    node.asText()),
                            request.id);
                }
            }
        }
        String text = data.path(JSON.SPEED).asText(block.getBlockSpeed());
        try {
            block.setBlockSpeed(text);
        } catch (JmriException ex) {
            throw new JsonException(HttpServletResponse.SC_BAD_REQUEST,
                    Bundle.getMessage(request.locale, JsonException.ERROR_BAD_PROPERTY_VALUE, text, JSON.SPEED, type),
                    request.id);
        }
        block.setCurvature(data.path(JsonBlock.CURVATURE).asInt(block.getCurvature()));
        block.setDirection(data.path(JSON.DIRECTION).asInt(block.getDirection()));
        if (data.path(JSON.LENGTH).isNumber()) {
            block.setLength(data.path(JSON.LENGTH).floatValue());
        }
        block.setPermissiveWorking(data.path(JsonBlock.PERMISSIVE).asBoolean(block.getPermissiveWorking()));
        return this.doGet(block, name, type, request);
    }

    @Override
    protected void doDelete(Block bean, String name, String type, JsonNode data, JsonRequest request)
            throws JsonException {
        deleteBean(bean, name, type, data, request);
    }

    @Override
    public JsonNode doSchema(String type, boolean server, JsonRequest request) throws JsonException {
        switch (type) {
            case BLOCK:
            case BLOCKS:
                return doSchema(type,
                        server,
                        "jmri/server/json/block/block-server.json",
                        "jmri/server/json/block/block-client.json",
                        request.id);
            default:
                throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        Bundle.getMessage(request.locale, JsonException.ERROR_UNKNOWN_TYPE, type), request.id);
        }
    }

    @Override
    protected String getType() {
        return BLOCK;
    }

    @Override
    protected ProvidingManager<Block> getProvidingManager() {
        return InstanceManager.getDefault(BlockManager.class);
    }

}
