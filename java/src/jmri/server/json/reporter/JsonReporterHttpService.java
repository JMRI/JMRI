package jmri.server.json.reporter;

import static jmri.server.json.reporter.JsonReporter.LAST_REPORT;
import static jmri.server.json.reporter.JsonReporter.REPORT;
import static jmri.server.json.reporter.JsonReporter.REPORTER;
import static jmri.server.json.reporter.JsonReporter.REPORTERS;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javax.servlet.http.HttpServletResponse;
import jmri.InstanceManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.server.json.JSON;
import jmri.server.json.JsonException;
import jmri.server.json.JsonNamedBeanHttpService;
import jmri.server.json.JsonRequest;

/**
 *
 * @author Randall Wood Copyright 2016, 2018, 2019
 */
public class JsonReporterHttpService extends JsonNamedBeanHttpService<Reporter> {

    public JsonReporterHttpService(ObjectMapper mapper) {
        super(mapper);
    }

    @Override
    public ObjectNode doPost(Reporter reporter, String name, String type, JsonNode data, JsonRequest request) throws JsonException {
        if (data.path(JSON.USERNAME).isTextual()) {
            reporter.setUserName(data.path(JSON.USERNAME).asText());
        }
        if (data.path(JSON.COMMENT).isTextual()) {
            reporter.setComment(data.path(JSON.COMMENT).asText());
        }
        if (!data.path(REPORT).isMissingNode()) {
            if (data.path(REPORT).isNull()) {
                reporter.setReport(null);
            } else {
                String report = data.path(REPORT).asText();
                Object current = reporter.getCurrentReport();
                // keep an object, such as an idTag, if the client sent back the text the server sends for it
                if (current == null || current instanceof String || !report.equals(reportText(current))) {
                    reporter.setReport(report);
                }
            }
        }
        return doGet(reporter, name, type, request);
    }

    private String reportText(Object report) {
        return report instanceof jmri.Reportable ? ((jmri.Reportable) report).toReportString() : report.toString();
    }

    @Override
    public ObjectNode doGet(Reporter reporter, String name, String type, JsonRequest request) throws JsonException {
        ObjectNode root = getNamedBean(reporter, name, getType(), request); // throws JsonException if reporter == null
        ObjectNode data = root.withObject(JSON.DATA);
        data.put(JSON.STATE, reporter.getState());
        Object cr = reporter.getCurrentReport();
        if (cr != null) {
            String report = reportText(cr);
            data.put(REPORT, report);
            //value matches text displayed on panel
            data.put(JSON.VALUE, (report.isEmpty() ? Bundle.getMessage(request.locale, "Blank") : report));
        } else {
            data.putNull(REPORT);
            data.put(JSON.VALUE, Bundle.getMessage(request.locale, "NoReport"));
        }
        Object lr = reporter.getLastReport();
        if (lr != null) {
            data.put(LAST_REPORT, reportText(lr));
        } else {
            data.putNull(LAST_REPORT);
        }
        return root;
    }

    @Override
    protected void doDelete(Reporter reporter, String name, String type, JsonNode data, JsonRequest request) throws JsonException {
        super.deleteBean(reporter, name, type, data, request);
    }

    @Override
    public JsonNode doSchema(String type, boolean server, JsonRequest request) throws JsonException {
        switch (type) {
            case REPORTER:
            case REPORTERS:
                return doSchema(type,
                        server,
                        "jmri/server/json/reporter/reporter-server.json",
                        "jmri/server/json/reporter/reporter-client.json",
                        request.id);
            default:
                throw new JsonException(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Bundle.getMessage(request.locale, JsonException.ERROR_UNKNOWN_TYPE, type), request.id);
        }
    }

    @Override
    protected ReporterManager getProvidingManager() {
        return InstanceManager.getDefault(ReporterManager.class);
    }

    @Override
    protected String getType() {
        return REPORTER;
    }
}
