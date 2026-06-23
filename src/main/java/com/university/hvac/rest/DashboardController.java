package com.university.hvac.rest;

import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.history.HistoricActivityInstance;
import org.camunda.bpm.engine.history.HistoricDetail;
import org.camunda.bpm.engine.history.HistoricProcessInstance;
import org.camunda.bpm.engine.history.HistoricVariableInstance;
import org.camunda.bpm.engine.history.HistoricVariableUpdate;
import org.camunda.bpm.engine.repository.ProcessDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * REST Controller providing endpoints for the Sustainability Analytics Dashboard.
 */
@RestController
@RequestMapping("/api/dashboard")
@CrossOrigin(origins = "*")
public class DashboardController {

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private HistoryService historyService;

    /**
     * Retrieves the most recently deployed process definition from the Camunda repository.
     * Sorts the results manually by deployment ID to guarantee the latest version is returned.
     *
     * @return ProcessDefinition the latest deployed process
     * @throws RuntimeException if no processes are found
     */
    private ProcessDefinition getLatestDeployedProcess() {
        List<ProcessDefinition> processDefs = repositoryService.createProcessDefinitionQuery()
                .latestVersion()
                .list();

        if (processDefs.isEmpty()) {
            throw new RuntimeException("No process definitions found in Camunda.");
        }

        processDefs.sort((p1, p2) -> p2.getDeploymentId().compareTo(p1.getDeploymentId()));
        return processDefs.get(0);
    }

    /**
     * Exposes the raw XML of the latest deployed BPMN process to be rendered by the frontend.
     */
    @GetMapping("/process-xml")
    public ResponseEntity<Map<String, String>> getLatestProcessXml() {
        try {
            ProcessDefinition latestProcess = getLatestDeployedProcess();

            InputStream xmlStream = repositoryService.getProcessModel(latestProcess.getId());
            String xml = new String(xmlStream.readAllBytes(), StandardCharsets.UTF_8);

            Map<String, String> response = new HashMap<>();
            response.put("xml", xml);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            Map<String, String> errorResponse = new HashMap<>();
            errorResponse.put("error", "Process missing or not deployed.");
            return ResponseEntity.status(404).body(errorResponse);
        }
    }

    /**
     * Retrieves historic process execution statistics and variable trends.
     * Uses the dynamic key of the latest deployed process to filter the history securely.
     */
    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getSustainabilityStats(
            @RequestParam(required = false) String start,
            @RequestParam(required = false) String end,
            @RequestParam(defaultValue = "100") int limit) {

        Map<String, Object> stats = new HashMap<>();

        ProcessDefinition latestProcess;
        try {
            latestProcess = getLatestDeployedProcess();
        } catch (Exception e) {
            return ResponseEntity.status(404).body(Collections.emptyMap());
        }

        var processQuery = historyService.createHistoricProcessInstanceQuery()
                .processDefinitionKey(latestProcess.getKey())
                .orderByProcessInstanceStartTime().desc();

        if (start != null && !start.isEmpty()) processQuery.startedAfter(Date.from(Instant.parse(start)));
        if (end != null && !end.isEmpty()) processQuery.startedBefore(Date.from(Instant.parse(end)));

        List<HistoricProcessInstance> recentInstances = processQuery.listPage(0, limit);
        Collections.reverse(recentInstances);

        Map<String, Set<String>> taskVariables = new HashMap<>();
        Map<String, Map<String, Double>> instanceVars = new HashMap<>();
        Set<String> numericVarNames = new HashSet<>();

        int mappingCount = 0;

        for (HistoricProcessInstance pi : recentInstances) {
            String piId = pi.getId();

            List<HistoricVariableInstance> vars = historyService.createHistoricVariableInstanceQuery()
                    .processInstanceId(piId)
                    .list();

            for (HistoricVariableInstance v : vars) {
                if (v.getValue() instanceof Number) {
                    String varName = v.getName();
                    Double val = ((Number) v.getValue()).doubleValue();
                    instanceVars.computeIfAbsent(piId, k -> new HashMap<>()).put(varName, val);
                    numericVarNames.add(varName);
                }
            }

            if (mappingCount < 5) {
                List<HistoricActivityInstance> activities = historyService.createHistoricActivityInstanceQuery()
                        .processInstanceId(piId)
                        .list();

                Map<String, String> actInstToActId = new HashMap<>();
                for (HistoricActivityInstance hai : activities) {
                    actInstToActId.put(hai.getId(), hai.getActivityId());
                }

                List<HistoricDetail> details = historyService.createHistoricDetailQuery()
                        .variableUpdates()
                        .processInstanceId(piId)
                        .list();

                boolean foundVars = false;
                for (HistoricDetail detail : details) {
                    HistoricVariableUpdate update = (HistoricVariableUpdate) detail;
                    String actInstId = update.getActivityInstanceId();

                    if (actInstId != null && actInstToActId.containsKey(actInstId)) {
                        String activityId = actInstToActId.get(actInstId);
                        taskVariables.computeIfAbsent(activityId, k -> new HashSet<>()).add(update.getVariableName());
                        foundVars = true;
                    }
                }
                if (foundVars) mappingCount++;
            }
        }

        List<String> labels = new ArrayList<>();
        Map<String, List<Double>> trends = new HashMap<>();
        for (String varName : numericVarNames) {
            trends.put(varName, new ArrayList<>());
        }

        for (HistoricProcessInstance pi : recentInstances) {
            String piId = pi.getId();
            Map<String, Double> varsForInstance = instanceVars.getOrDefault(piId, new HashMap<>());

            labels.add(DateTimeFormatter.ISO_INSTANT.format(pi.getStartTime().toInstant()));
            for (String varName : numericVarNames) {
                trends.get(varName).add(varsForInstance.get(varName));
            }
        }

        stats.put("labels", labels);
        stats.put("trends", trends);
        stats.put("task_variables", taskVariables);
        stats.put("total_executions", recentInstances.size());

        return ResponseEntity.ok(stats);
    }
}