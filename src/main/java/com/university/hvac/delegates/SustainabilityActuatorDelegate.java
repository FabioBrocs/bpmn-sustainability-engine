package com.university.hvac.delegates;

import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Generic Actuator: evaluates parameters against optimal ranges and logs actions.
 */
@Component("sustainabilityActuator")
public class SustainabilityActuatorDelegate implements JavaDelegate {

    private static final Logger LOGGER = LoggerFactory.getLogger(SustainabilityActuatorDelegate.class);

    @Autowired
    private SustainabilitySensorReaderDelegate sensorReader;

    /**
     * Executes native actuator logic and subsequently processes sustainability data
     * related to the action taken (e.g., energy consumption tracking).
     */
    @Override
    public void execute(DelegateExecution execution) throws Exception {

        String targetEntity = (String) execution.getVariable("deviceId");
        if (targetEntity == null) targetEntity = "Unknown Entity";

        String action = (String) execution.getVariable("action");
        String stateVar = (String) execution.getVariable("stateVariableName");

        if (action != null && !action.isEmpty()) {
            LOGGER.info("[ACTUATOR] Executing forced command '{}' on {}.", action, targetEntity);
            if (stateVar != null) execution.setVariable(stateVar, action);
        } else {
            String metricVarName = (String) execution.getVariable("temperatureVariableName");
            if (metricVarName != null) {
                Double currentValue = (Double) execution.getVariable(metricVarName);

                if (currentValue == null) {
                    LOGGER.warn("[ACTUATOR]  Error: No metric data found for variable '{}'. Aborting.", metricVarName);
                } else {
                    double minOptimal = 0.0;
                    double maxOptimal = 100.0;

                    try {
                        if (execution.getVariable("optimalTempMin") != null) minOptimal = Double.parseDouble(execution.getVariable("optimalTempMin").toString());
                        if (execution.getVariable("optimalTempMax") != null) maxOptimal = Double.parseDouble(execution.getVariable("optimalTempMax").toString());
                    } catch (Exception e) {
                        LOGGER.warn("[ACTUATOR] Missing or invalid bounds. Using defaults (0 - 100).");
                    }

                    LOGGER.info("[ANALYZER] Entity '{}': Current metric '{}' is {}. (Ideal range: {} - {})",
                            targetEntity, metricVarName, String.format("%.3f", currentValue), minOptimal, maxOptimal);

                    if (currentValue > maxOptimal) {
                        LOGGER.info("   -> OVER LIMIT! Action required to reduce metric.");
                        if (stateVar != null) execution.setVariable(stateVar, "REDUCE");
                    } else if (currentValue < minOptimal) {
                        LOGGER.info("   -> UNDER LIMIT! Action required to increase metric.");
                        if (stateVar != null) execution.setVariable(stateVar, "INCREASE");
                    } else {
                        LOGGER.info("   -> PERFECT RANGE! Entity operating in ECO/Optimal mode.");
                        if (stateVar != null) execution.setVariable(stateVar, "OPTIMAL");
                    }
                }
            }
        }

        LOGGER.info("========== LOGGING ENERGY METRICS FOR TASK: {} ==========", execution.getCurrentActivityName());
        try {
            sensorReader.extractAndProcessIndicators(execution);
            LOGGER.info("========== ENERGY METRICS SAVED ==========");
        } catch (Exception e) {
            LOGGER.error("[ACTUATOR] Failed to process sustainability metrics.", e);
        }
    }
}