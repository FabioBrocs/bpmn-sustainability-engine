package com.university.hvac.delegates;

import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Generic logic to check boolean availability states (e.g., Schedule, Room occupancy, Machine status).
 */
@Component("scheduleChecker")
public class ScheduleCheckerDelegate implements JavaDelegate {

    private static final Logger LOGGER = LoggerFactory.getLogger(ScheduleCheckerDelegate.class);

    @Value("${sustainability.testing-mode:true}")
    private boolean isTestingMode;

    /**
     * Executes the delegation logic to evaluate the entity status.
     * In testing mode, it generates a randomized boolean status.
     * In production mode, it attempts to read an external boolean flag.
     */
    @Override
    public void execute(DelegateExecution execution) throws Exception {
        String targetResultVar = (String) execution.getVariable("resultVariableName");

        if (targetResultVar == null || targetResultVar.isEmpty()) {
            LOGGER.warn("[CALENDAR] No resultVariableName provided. Skipping.");
            return;
        }

        boolean status;

        if (isTestingMode) {
            status = Math.random() > 0.4;
        } else {
            Object externalStatus = execution.getVariable(targetResultVar + "_external");
            status = externalStatus != null ? (Boolean) externalStatus : false;
        }

        execution.setVariable(targetResultVar, status);
        LOGGER.info("[CALENDAR] Evaluated status for variable '{}': {}", targetResultVar, status);
    }
}