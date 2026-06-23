#  Spring Boot Sustainability Engine

[![Java: 17+](https://img.shields.io/badge/Java-17%2B-ED8B00?style=flat&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.x-6DB33F?style=flat&logo=spring&logoColor=white)](https://spring.io/projects/spring-boot)
[![Camunda: 7.x](https://img.shields.io/badge/Camunda-7.x-orange.svg)](https://camunda.com/)

A powerful Spring Boot backend designed to execute BPMN models, evaluate complex sustainability formulas via **SpEL (Spring Expression Language)**, and feed real-time execution history to front-end dashboards.

This application is **Part 2 of a 3-Tier Architecture**:
1.  **[Sustainability Extension](https://github.com/FabioBrocs/bpmn-sustainability-extension):** The Camunda Modeler UI plugin.
2.  **Sustainability Engine (This Repo):** The Java backend executing the metrics.
3.  **[Sustainability Analytics Dashboard](https://github.com/FabioBrocs/bpmn-sustainability-dashboard):** The React frontend.

---

## Features

-   **BPMN XML Parsing:** Reads custom `<sust:sustainabilityData>` tags directly from the BPMN definitions during process execution.
-   **Dynamic SpEL Evaluation:** Evaluates string-based formulas (e.g., *Thermal Sensation Index*) mapping process variables to formula contexts in real-time.
-   **Mock Data Generation:** Built-in `testing-mode` intelligently generates sensor data (with ±10% variance) using boundaries defined in the master JSON dictionary.
-   **Automated Actuation:** Compares environmental conditions against ideal targets to trigger automatic actions (Increase, Reduce, Optimal).
-   **RESTful History API:** Exposes historical execution trends and process XML directly to the React Dashboard via `/api/dashboard/*`.

---

## Setup & Configuration

### Prerequisites
- JDK 17 or higher
- Maven 3.8+
- Camunda BPM 7 (embedded via Spring Boot Starter)

### The Master Dictionary
This application relies on the shared `sustainability-dictionary.json`. Ensure this file is placed in the `src/main/resources/` directory. It dictates the formula expressions and sensor boundaries.

### Application Properties
Configure the engine behavior in `src/main/resources/application.properties`:

```properties
# Server Port
server.port=8080

# Sustainability Engine specific configurations
# Set to 'false' to read actual variables from external IoT webhooks.
# Set to 'true' to auto-generate mock values for rapid testing.
sustainability.testing-mode=true

# Camunda Database Config (H2 In-Memory for testing)
spring.datasource.url=jdbc:h2:mem:camunda;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE
spring.datasource.username=sa
spring.datasource.password=
```

---

##  Usage (Java Delegates)

To bind a BPMN Service Task to the engine, configure the `Implementation` type to `Delegate Expression` and use one of the following beans:

* **`${sustainabilitySensorReader}`**: The core engine. Parses the XML extensions of the current task, collects external (or mock) variables, and evaluates all calculated sustainability metrics.
* **`${sustainabilityActuator}`**: Compares a `temperatureVariableName` against `optimalTempMin/Max` ranges and outputs a recommended `action`. It automatically calls the sensor reader afterwards.
* **`${scheduleChecker}`**: Evaluates calendar/boolean states (e.g., room occupancy).

---

## API Endpoints

The engine provides a `DashboardController` for external React applications:

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/dashboard/process-xml` | Returns the raw XML of the latest deployed BPMN diagram. |
| `GET` | `/api/dashboard/stats` | Returns historic execution data, trends, and task-variable mappings. Accepts `start`, `end`, and `limit` query params. |

---

## License
MIT License