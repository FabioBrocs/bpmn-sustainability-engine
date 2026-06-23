package com.university.hvac.delegates;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.camunda.bpm.model.xml.instance.ModelElementInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.expression.MapAccessor;
import org.springframework.core.io.Resource;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads sustainability data defined in the BPMN Modeler and evaluates sensors or complex SpEL formulas.
 */
@Component("sustainabilitySensorReader")
public class SustainabilitySensorReaderDelegate implements JavaDelegate, InitializingBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(SustainabilitySensorReaderDelegate.class);

    private final Resource dictionaryResource;
    private final ObjectMapper objectMapper;
    private JsonNode dictionaryNode;

    @Value("${sustainability.testing-mode:true}")
    private boolean isTestingMode;

    @Autowired
    public SustainabilitySensorReaderDelegate(
            @Value("classpath:sustainability-dictionary.json") Resource dictionaryResource,
            ObjectMapper objectMapper) {
        this.dictionaryResource = dictionaryResource;
        this.objectMapper = objectMapper;
    }

    /**
     * Initializes the dictionary node by reading the configuration file on application startup.
     */
    @Override
    public void afterPropertiesSet() throws Exception {
        if (dictionaryResource.exists()) {
            dictionaryNode = objectMapper.readTree(dictionaryResource.getInputStream());
            LOGGER.info("[SYSTEM] Sustainability Dictionary loaded. (Testing Mode: {})", isTestingMode);
        } else {
            LOGGER.warn("[SYSTEM] Sustainability Dictionary not found in classpath!");
        }
    }

    /**
     * Main execution block that triggers data acquisition for the current task.
     */
    @Override
    public void execute(DelegateExecution execution) throws Exception {
        LOGGER.info("========== SENSOR ACQUISITION FOR TASK: {} ==========", execution.getCurrentActivityName());
        extractAndProcessIndicators(execution);
        LOGGER.info("========== ACQUISITION FINISHED ==========");
    }

    /**
     * Navigates the BPMN DOM elements to locate and extract the custom SustainabilityData node.
     */
    public void extractAndProcessIndicators(DelegateExecution execution) {
        ModelElementInstance taskElement = execution.getBpmnModelElementInstance();
        ExtensionElements extensionElements = (ExtensionElements) taskElement.getUniqueChildElementByType(ExtensionElements.class);

        if (extensionElements == null) return;

        DomElement extDom = extensionElements.getDomElement();
        DomElement sustainabilityDataNode = null;

        for (DomElement child : extDom.getChildElements()) {
            if (child.getLocalName() != null && child.getLocalName().toLowerCase().contains("sustainabilitydata")) {
                sustainabilityDataNode = child;
                break;
            }
        }

        if (sustainabilityDataNode != null) {
            processIndicators(execution, sustainabilityDataNode);
        }
    }

    /**
     * Processes RAW indicators first to populate the database context,
     * followed by CALCULATED indicators that depend on the raw data.
     */
    private void processIndicators(DelegateExecution execution, DomElement sustainabilityDataNode) {
        List<DomElement> indicators = sustainabilityDataNode.getChildElements();

        for (DomElement indicator : indicators) {
            if (indicator.getLocalName() != null && indicator.getLocalName().toLowerCase().contains("indicator")) {
                String type = indicator.getAttribute("type");
                boolean isCalculated = "calculated".equalsIgnoreCase(type) || indicator.getAttribute("formulaId") != null;
                if (!isCalculated) processMeasurementNode(execution, indicator, false);
            }
        }

        for (DomElement indicator : indicators) {
            if (indicator.getLocalName() != null && indicator.getLocalName().toLowerCase().contains("indicator")) {
                String type = indicator.getAttribute("type");
                boolean isCalculated = "calculated".equalsIgnoreCase(type) || indicator.getAttribute("formulaId") != null;
                if (isCalculated) processMeasurementNode(execution, indicator, true);
            }
        }
    }

    /**
     * Evaluates a single measurement node, applying formulas if calculated or fetching sensor data if raw.
     * Extracts suffix values directly from variable mappings and sets the final execution variables.
     */
    private void processMeasurementNode(DelegateExecution execution, DomElement indicator, boolean isCalculated) {
        String indicatorName = indicator.getAttribute("name");
        String indicatorId = indicator.getAttribute("id");
        if (indicatorName == null || indicatorName.isEmpty()) indicatorName = indicatorId;
        if (indicatorName == null) indicatorName = "unknown";

        String formulaId = indicator.getAttribute("formulaId");
        List<DomElement> measurements = indicator.getChildElements();

        if (isCalculated) {
            LOGGER.info("[DEBUG-INIT] Processing Calculated Indicator: '{}'", indicatorName);
            Map<String, Double> formulaVariables = new HashMap<>();

            String baseName = indicatorName.replace(" ", "_").toLowerCase();
            String targetVar = baseName;
            String detectedSuffix = "";

            for (DomElement measurement : measurements) {
                if (measurement.getLocalName() != null && measurement.getLocalName().toLowerCase().contains("measurement")) {
                    String varSymbol = measurement.getAttribute("variable");
                    String dataSource = measurement.getAttribute("dataSource");

                    if (varSymbol == null && dataSource != null && !dataSource.isEmpty()) {
                        targetVar = dataSource;
                    }

                    if (varSymbol != null && !varSymbol.isEmpty() && dataSource != null && !dataSource.isEmpty()) {

                        if (detectedSuffix.isEmpty() && dataSource.contains("_")) {
                            detectedSuffix = dataSource.substring(dataSource.lastIndexOf("_"));
                        }

                        Object val = execution.getVariable(dataSource);
                        if (val instanceof Number) {
                            formulaVariables.put(varSymbol, ((Number) val).doubleValue());
                        }
                    }
                }
            }

            if (targetVar.equals(baseName) && !detectedSuffix.isEmpty()) {
                targetVar += detectedSuffix;
            }

            double calcValue = evaluateFormulaFromJson(execution, indicatorId, indicatorName, formulaId, formulaVariables);
            execution.setVariable(targetVar, calcValue);
            LOGGER.info(" -> [SAVED] DYNAMIC CALC: {} = {}", targetVar, String.format("%.3f", calcValue));
            return;
        }

        for (DomElement measurement : measurements) {
            if (measurement.getLocalName() != null && measurement.getLocalName().toLowerCase().contains("measurement")) {
                String dataSource = measurement.getAttribute("dataSource");

                if (dataSource == null || dataSource.isEmpty()) {
                    dataSource = indicatorName.replace(" ", "_").toLowerCase() + "_" + System.currentTimeMillis();
                }

                double rawValue = resolveRawSensorValue(execution, dataSource, indicatorName);
                execution.setVariable(dataSource, rawValue);
                LOGGER.info(" -> [SAVED] RAW DATA: {} = {}", dataSource, String.format("%.3f", rawValue));
            }
        }
    }

    /**
     * Generates mock data within a 10% range of the average bounds during testing,
     * or reads actual external variable data during production. Rounds the result to 3 decimal places.
     */
    private double resolveRawSensorValue(DelegateExecution execution, String dataSource, String indicatorName) {
        if (isTestingMode) {
            if (dictionaryNode != null) {
                for (JsonNode ind : dictionaryNode.path("indicators")) {
                    String id = ind.path("id").asText().replaceAll("[_\\s]", "").toLowerCase();
                    String name = indicatorName.replaceAll("[_\\s]", "").toLowerCase();

                    if (id.equals(name)) {
                        JsonNode config = ind.path("chartConfig");
                        if (!config.isMissingNode()) {
                            double min = config.path("min").asDouble(0.0);
                            double max = config.path("max").asDouble(100.0);

                            double average = (max + min) / 2.0;
                            double variation = max * 0.10;
                            double randomOffset = (Math.random() * 2 * variation) - variation;

                            double generatedValue = average + randomOffset;
                            return Math.round(generatedValue * 1000.0) / 1000.0;
                        }
                    }
                }
            }

            double fallbackValue = 50.0 + ((Math.random() * 20.0) - 10.0);
            return Math.round(fallbackValue * 1000.0) / 1000.0;

        } else {
            Object externalValue = execution.getVariable(dataSource);
            if (externalValue instanceof Number) {
                return ((Number) externalValue).doubleValue();
            } else {
                LOGGER.warn("[PROD-WARN] Missing external data for variable '{}'. Returning 0.0", dataSource);
                return 0.0;
            }
        }
    }

    /**
     * Reads the expression string from the JSON dictionary, binds contextual variables,
     * and dynamically executes the SpEL formula, returning a safely rounded result.
     */
    private double evaluateFormulaFromJson(DelegateExecution execution, String indicatorId, String indicatorName, String formulaId, Map<String, Double> mappedVariables) {
        if (dictionaryNode == null) return 0.0;

        String expression = null;
        JsonNode variablesDef = null;

        JsonNode indicators = dictionaryNode.path("indicators");
        String safeXmlId = indicatorId != null ? indicatorId.replaceAll("[_\\s]", "").toLowerCase() : "";
        String safeXmlName = indicatorName != null ? indicatorName.replaceAll("[_\\s]", "").toLowerCase() : "";

        for (JsonNode ind : indicators) {
            String jsonId = ind.path("id").asText().replaceAll("[_\\s]", "").toLowerCase();
            String jsonLabel = ind.path("label").asText().replaceAll("[_\\s]", "").toLowerCase();

            if (jsonId.equals(safeXmlId) || jsonId.equals(safeXmlName) || jsonLabel.equals(safeXmlId) || jsonLabel.equals(safeXmlName)) {
                JsonNode formulas = ind.path("formulas");
                for (JsonNode form : formulas) {
                    if (form.path("id").asText().equalsIgnoreCase(formulaId)) {
                        expression = form.path("expression").asText();
                        variablesDef = form.path("variables");
                        break;
                    }
                }
            }
        }

        if (expression == null || expression.isEmpty()) return 0.0;

        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("V", 5.0);
        expression = expression.replaceAll("\\bV\\b", "#V");

        if (variablesDef != null && variablesDef.isArray()) {
            for (JsonNode varDef : variablesDef) {
                String varId = varDef.path("id").asText();
                Double finalValue = null;

                if (mappedVariables != null && mappedVariables.containsKey(varId)) {
                    finalValue = mappedVariables.get(varId);
                } else {
                    String desc = varDef.path("description").asText().toLowerCase();
                    for (Map.Entry<String, Object> entry : execution.getVariables().entrySet()) {
                        String dbKey = entry.getKey().toLowerCase();
                        if (entry.getValue() instanceof Number) {
                            String cleanKey = dbKey.replaceAll("_?[ab]$", "");
                            if (desc.startsWith(cleanKey) || cleanKey.startsWith(desc)) {
                                finalValue = ((Number) entry.getValue()).doubleValue();
                                break;
                            }
                        }
                    }
                }

                if (finalValue == null) finalValue = 0.0;

                context.setVariable(varId, finalValue);
                expression = expression.replaceAll("\\b" + varId + "\\b", "#" + varId);
            }
        }

        try {
            ExpressionParser parser = new SpelExpressionParser();
            Double result = parser.parseExpression(expression).getValue(context, Double.class);

            if (result != null) {
                return Math.round(result * 1000.0) / 1000.0;
            }
            return 0.0;

        } catch (Exception e) {
            LOGGER.error("[DEBUG-ERROR] Evaluation CRASHED! Expression: {}", expression, e);
            return 0.0;
        }
    }
}