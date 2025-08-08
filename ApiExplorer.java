import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.stage.Stage;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;


/**
 * A JavaFX desktop application to explore the Ignition API, avoiding browser CORS issues.
 *
 * HOW TO COMPILE AND RUN:
 *
 * 1.  Prerequisites:
 * a. JDK 11 or newer.
 * b. JavaFX SDK: Download from https://gluonhq.com/products/javafx/
 * c. json-simple JAR: Download 'json-simple-1.1.1.jar' from Maven Central.
 * https://repo1.maven.org/maven2/com/googlecode/json-simple/json-simple/1.1.1/
 *
 * 2.  File Setup:
 * - Save this code as `ApiExplorer.java`.
 * - Place `ApiExplorer.java`, `openapi.json`, and `json-simple-1.1.1.jar` in the same folder.
 *
 * 3.  Compile (from your terminal in the folder):
 * - Replace `/path/to/your/javafx-sdk/lib` with the actual path to your JavaFX lib folder.
 *
 * For Windows:
 * javac --module-path "\path\to\your\javafx-sdk\lib" --add-modules javafx.controls,javafx.fxml -cp json-simple-1.1.1.jar ApiExplorer.java
 *
 * For macOS/Linux:
 * javac --module-path /path/to/your/javafx-sdk/lib --add-modules javafx.controls,javafx.fxml -cp json-simple-1.1.1.jar ApiExplorer.java
 *
 * 4.  Run (from your terminal in the folder):
 * - Note the classpath separator: `.` for the current directory, then `;` (Win) or `:` (Mac/Linux).
 *
 * For Windows:
 * java --module-path "\path\to\your\javafx-sdk\lib" --add-modules javafx.controls,javafx.fxml -cp ".;json-simple-1.1.1.jar" ApiExplorer
 *
 * For macOS/Linux:
 * java --module-path /path/to/your/javafx-sdk/lib --add-modules javafx.controls,javafx.fxml -cp ".:json-simple-1.1.1.jar" ApiExplorer
 */
public class ApiExplorer extends Application {

    private static final String SPEC_FILE = "openapi.json";
    private final Map<String, List<Endpoint>> allEndpointsByTag = new TreeMap<>();
    private VBox detailsView;
    private TextField gatewayUrlField;
    private PasswordField apiTokenField; // Reverted to PasswordField
    private Accordion endpointAccordion;
    private TextField searchField;
    private ComboBox<String> categoryFilter;
    private TextArea localInfoArea;

    // A simple record to hold endpoint data
    private record Endpoint(String method, String path, JSONObject details) {
        @Override
        public String toString() {
            Object summaryObj = details.get("summary");
            String summary = (summaryObj != null && !summaryObj.toString().isEmpty()) ? summaryObj.toString() : path;
            return String.format("[%s] %s", method.toUpperCase(), summary);
        }
    }

    @Override
    public void start(Stage primaryStage) {
        loadApiSpec();

        primaryStage.setTitle("Ignition API Explorer v7");
        BorderPane root = new BorderPane();

        // --- Create UI Components ---
        VBox leftPanel = createLeftPanel();
        VBox centerPanel = createCenterPanel();
        GridPane topPanel = createTopPanel();

        root.setTop(topPanel);
        root.setLeft(leftPanel);
        root.setCenter(centerPanel);

        // Initial population of the endpoint list and local info
        updateEndpointListView();
        fetchLocalGatewayInfo();

        Scene scene = new Scene(root, 1400, 900);
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private GridPane createTopPanel() {
        gatewayUrlField = new TextField("http://localhost:8088");
        gatewayUrlField.setPromptText("Enter Ignition Gateway Base URL");

        // Reverted to a single PasswordField to keep the token secure
        apiTokenField = new PasswordField();
        apiTokenField.setPromptText("e.g., Logger:ZUUoXPVgTVTLoje38TLXTMsGyb0KOUaUEZen_Y-GM14");
        
        Button reloadButton = new Button("Reload Spec");
        reloadButton.setOnAction(e -> reloadSpecAndUi());

        GridPane topGrid = new GridPane();
        topGrid.setHgap(10);
        topGrid.setVgap(10);
        topGrid.setPadding(new Insets(10));

        topGrid.add(new Label("Gateway URL:"), 0, 0);
        topGrid.add(gatewayUrlField, 1, 0);
        topGrid.add(new Label("X-Ignition-API-Token:"), 0, 1);
        topGrid.add(apiTokenField, 1, 1);
        topGrid.add(reloadButton, 2, 0, 1, 2); // Span 2 rows

        GridPane.setHgrow(gatewayUrlField, Priority.ALWAYS);
        GridPane.setHgrow(apiTokenField, Priority.ALWAYS);

        return topGrid;
    }

    private VBox createLeftPanel() {
        // --- Search and Filter Controls ---
        searchField = new TextField();
        searchField.setPromptText("Search endpoints...");
        searchField.textProperty().addListener((obs, oldVal, newVal) -> updateEndpointListView());

        categoryFilter = new ComboBox<>();
        categoryFilter.getItems().add("All");
        categoryFilter.getItems().add("Gateway Configuration");
        categoryFilter.getSelectionModel().select("All");
        categoryFilter.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> updateEndpointListView());

        VBox filterBox = new VBox(10, new Label("Filters"), searchField, categoryFilter);

        // --- Endpoint List ---
        endpointAccordion = new Accordion();
        ScrollPane leftScrollPane = new ScrollPane(endpointAccordion);
        leftScrollPane.setFitToWidth(true);
        VBox.setVgrow(leftScrollPane, Priority.ALWAYS);

        // --- Local Info Panel ---
        localInfoArea = new TextArea("Checking for local gateway...");
        localInfoArea.setEditable(false);
        localInfoArea.setPrefHeight(120);
        localInfoArea.setFont(Font.font("Monospaced", 11));
        VBox infoBox = new VBox(5, new Label("Local Gateway Info"), localInfoArea);

        VBox leftPanel = new VBox(10, filterBox, leftScrollPane, infoBox);
        leftPanel.setPadding(new Insets(10));
        leftPanel.setPrefWidth(400);

        return leftPanel;
    }
    
    private VBox createCenterPanel() {
        detailsView = new VBox(15);
        detailsView.setPadding(new Insets(20));
        
        Text welcomeText = new Text("Select an endpoint from the left to begin.");
        welcomeText.setFont(Font.font("System", 18));
        detailsView.getChildren().add(welcomeText);
        
        ScrollPane centerScrollPane = new ScrollPane(detailsView);
        centerScrollPane.setFitToWidth(true);

        return new VBox(centerScrollPane);
    }

    private void loadApiSpec() {
        allEndpointsByTag.clear();
        JSONParser parser = new JSONParser();
        try (FileReader reader = new FileReader(SPEC_FILE)) {
            JSONObject apiSpec = (JSONObject) parser.parse(reader);
            JSONObject paths = (JSONObject) apiSpec.get("paths");

            for (Object pathKey : paths.keySet()) {
                String path = (String) pathKey;
                JSONObject methods = (JSONObject) paths.get(path);
                for (Object methodKey : methods.keySet()) {
                    String method = (String) methodKey;
                    JSONObject details = (JSONObject) methods.get(method);
                    Endpoint endpoint = new Endpoint(method, path, details);

                    JSONArray tags = (JSONArray) details.get("tags");
                    String tagName = (tags != null && !tags.isEmpty()) ? (String) tags.get(0) : "Default";
                    allEndpointsByTag.computeIfAbsent(tagName, k -> new ArrayList<>()).add(endpoint);
                }
            }
        } catch (IOException | ParseException e) {
            e.printStackTrace();
            Platform.runLater(() -> new Alert(Alert.AlertType.ERROR, "Failed to load or parse openapi.json.").showAndWait());
        }
    }
    
    private void reloadSpecAndUi() {
        loadApiSpec();
        updateEndpointListView();
        new Alert(Alert.AlertType.INFORMATION, "API Specification has been reloaded.").show();
    }

    private void updateEndpointListView() {
        String searchText = searchField.getText().toLowerCase().trim();
        String selectedCategory = categoryFilter.getSelectionModel().getSelectedItem();

        Map<String, List<Endpoint>> filteredEndpoints = allEndpointsByTag.entrySet().stream()
            .filter(entry -> "All".equals(selectedCategory) || ("Gateway Configuration".equals(selectedCategory) && entry.getKey().startsWith("config-")))
            .collect(Collectors.toMap(
                Map.Entry::getKey,
                entry -> entry.getValue().stream()
                    .filter(endpoint -> searchText.isEmpty() ||
                        endpoint.toString().toLowerCase().contains(searchText) ||
                        endpoint.path().toLowerCase().contains(searchText))
                    .collect(Collectors.toList())
            ));

        endpointAccordion.getPanes().clear();
        filteredEndpoints.forEach((tag, endpoints) -> {
            if (!endpoints.isEmpty()) {
                ListView<Endpoint> listView = new ListView<>(FXCollections.observableArrayList(endpoints));
                TitledPane pane = new TitledPane(tag, listView);
                endpointAccordion.getPanes().add(pane);
                listView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
                    if (newVal != null) displayEndpointDetails(newVal);
                });
            }
        });
    }

    private void displayEndpointDetails(Endpoint endpoint) {
        detailsView.getChildren().clear();

        Text summary = new Text(endpoint.details().get("summary").toString());
        summary.setFont(Font.font("System", FontWeight.BOLD, 18));
        Text pathText = new Text(String.format("[%s] %s", endpoint.method().toUpperCase(), endpoint.path()));
        pathText.setFont(Font.font("Monospaced", 14));
        Text description = new Text(endpoint.details().getOrDefault("description", "").toString());
        description.setWrappingWidth(700);
        detailsView.getChildren().addAll(summary, pathText, description, new Separator());

        GridPane paramsGrid = new GridPane();
        paramsGrid.setHgap(10);
        paramsGrid.setVgap(10);
        
        JSONArray params = (JSONArray) endpoint.details().get("parameters");
        if (params != null) {
            detailsView.getChildren().add(new Label("Parameters"));
            for (int i = 0; i < params.size(); i++) {
                JSONObject param = (JSONObject) params.get(i);
                String name = (String) param.get("name");
                String in = (String) param.get("in");
                Label paramLabel = new Label(String.format("%s (%s):", name, in));
                TextField paramField = new TextField();
                paramField.setId("param-" + name);
                
                JSONObject schema = (JSONObject) param.get("schema");
                if (schema != null && schema.containsKey("example")) {
                    Object exampleObj = schema.get("example");
                    String exampleStr = exampleObj.toString();
                    String finalExampleText = exampleStr;
                    JSONParser parser = new JSONParser();
                    try {
                        Object parsedJson = parser.parse(exampleStr);
                        if (parsedJson instanceof JSONObject) {
                            JSONObject exampleJson = (JSONObject) parsedJson;
                            if (exampleJson.size() == 1 && exampleJson.containsKey(name)) {
                                finalExampleText = exampleJson.get(name).toString();
                            }
                        }
                    } catch (ParseException ex) {
                        // Not JSON, use raw string
                    }
                    paramField.setPromptText(finalExampleText);
                    paramField.setText(finalExampleText);
                }
                
                paramsGrid.add(paramLabel, 0, i);
                paramsGrid.add(paramField, 1, i);
            }
            detailsView.getChildren().add(paramsGrid);
        }

        TextArea requestBodyArea = new TextArea();
        if (endpoint.method().equalsIgnoreCase("POST") || endpoint.method().equalsIgnoreCase("PUT")) {
            detailsView.getChildren().add(new Label("Request Body"));
            
            SplitPane bodySplitPane = new SplitPane();
            VBox schemaDetailBox = new VBox(10);
            schemaDetailBox.setPadding(new Insets(5));
            
            VBox exampleBox = new VBox(5);
            exampleBox.setPadding(new Insets(5));
            
            requestBodyArea.setPromptText("Enter or modify JSON body here...");
            requestBodyArea.setFont(Font.font("Monospaced"));
            requestBodyArea.setPrefHeight(200);
            
            exampleBox.getChildren().addAll(new Label("Example Payload"), requestBodyArea);
            VBox.setVgrow(requestBodyArea, Priority.ALWAYS);

            JSONObject requestBody = (JSONObject) endpoint.details().get("requestBody");
            if (requestBody != null) {
                JSONObject content = (JSONObject) requestBody.get("content");
                if (content != null) {
                    JSONObject mediaType = (JSONObject) content.get("application/json");
                    if (mediaType != null) {
                        JSONObject schema = (JSONObject) mediaType.get("schema");
                        if (schema != null) {
                            schemaDetailBox.getChildren().add(createSchemaView(schema));
                            JSONObject exampleJson = generateSampleFromSchema(schema);
                            requestBodyArea.setText(prettyPrintJson(exampleJson));
                        }
                    }
                }
            }
            
            bodySplitPane.getItems().addAll(new ScrollPane(schemaDetailBox), exampleBox);
            bodySplitPane.setDividerPositions(0.5);
            
            detailsView.getChildren().add(bodySplitPane);
        }

        TextArea responseArea = new TextArea();
        responseArea.setEditable(false);
        responseArea.setFont(Font.font("Monospaced"));
        responseArea.setPrefHeight(300);

        Button executeButton = new Button("Execute");
        executeButton.setOnAction(e -> executeRequest(endpoint, paramsGrid, requestBodyArea, responseArea));
        
        detailsView.getChildren().addAll(executeButton, new Label("Response"), responseArea);
    }
    
    private Node createSchemaView(JSONObject schema) {
        GridPane grid = new GridPane();
        grid.setHgap(15);
        grid.setVgap(8);
        grid.setPadding(new Insets(10));

        JSONObject properties = (JSONObject) schema.get("properties");
        if (properties == null) {
            return new Text("No properties defined in schema.");
        }
        
        int row = 0;
        for (Object key : properties.keySet()) {
            String propName = (String) key;
            JSONObject propDetails = (JSONObject) properties.get(key);
            
            String type = (String) propDetails.get("type");
            String description = (String) propDetails.getOrDefault("description", "No description.");
            
            Text nameText = new Text(propName);
            nameText.setFont(Font.font("Monospaced", FontWeight.BOLD, 12));
            
            Text typeText = new Text(type);
            typeText.setStyle("-fx-fill: #888888;");

            VBox nameAndType = new VBox(nameText, typeText);
            
            Text descText = new Text(description);
            descText.setWrappingWidth(300);

            grid.add(nameAndType, 0, row);
            grid.add(descText, 1, row);
            row++;
        }
        return grid;
    }
    
    private JSONObject generateSampleFromSchema(JSONObject schema) {
        JSONObject sample = new JSONObject();
        JSONObject properties = (JSONObject) schema.get("properties");
        if (properties != null) {
            for (Object key : properties.keySet()) {
                JSONObject propDetails = (JSONObject) properties.get(key);
                Object example = propDetails.get("example");
                if (example != null) {
                    sample.put(key, example);
                } else {
                    String type = (String) propDetails.get("type");
                    if ("string".equals(type)) sample.put(key, "");
                    else if ("integer".equals(type) || "number".equals(type)) sample.put(key, 0);
                    else if ("boolean".equals(type)) sample.put(key, false);
                    else if ("object".equals(type)) sample.put(key, new JSONObject());
                    else if ("array".equals(type)) sample.put(key, new JSONArray());
                }
            }
        }
        return sample;
    }

    private void executeRequest(Endpoint endpoint, GridPane paramsGrid, TextArea requestBodyArea, TextArea responseArea) {
        String baseUrl = gatewayUrlField.getText().trim();
        if (baseUrl.isEmpty()) {
            responseArea.setText("ERROR: Gateway URL cannot be empty.");
            return;
        }

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
        AtomicReference<String> finalPath = new AtomicReference<>(endpoint.path());
        StringBuilder queryParams = new StringBuilder();

        for (Node node : paramsGrid.getChildren()) {
            if (node instanceof TextField) {
                TextField field = (TextField) node;
                String paramName = field.getId().replace("param-", "");
                String value = field.getText();
                if (value != null && !value.isEmpty()) {
                    if (finalPath.get().contains("{" + paramName + "}")) {
                        finalPath.set(finalPath.get().replace("{" + paramName + "}", URLEncoder.encode(value, StandardCharsets.UTF_8)));
                    } else {
                        if (queryParams.length() == 0) queryParams.append("?");
                        else queryParams.append("&");
                        queryParams.append(URLEncoder.encode(paramName, StandardCharsets.UTF_8)).append("=").append(URLEncoder.encode(value, StandardCharsets.UTF_8));
                    }
                }
            }
        }

        String fullUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        fullUrl += finalPath.get() + queryParams.toString();

        HttpRequest.BodyPublisher bodyPublisher = requestBodyArea.getText().isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(requestBodyArea.getText());
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder().uri(URI.create(fullUrl)).header("Content-Type", "application/json");

        String token = apiTokenField.getText();
        if (token != null && !token.trim().isEmpty()) {
            // Use the X-Ignition-API-Token header as requested
            requestBuilder.header("X-Ignition-API-Token", token.trim());
        }

        switch (endpoint.method().toUpperCase()) {
            case "POST" -> requestBuilder.POST(bodyPublisher);
            case "PUT" -> requestBuilder.PUT(bodyPublisher);
            case "DELETE" -> requestBuilder.DELETE();
            default -> requestBuilder.GET();
        }

        try {
            responseArea.setText("Sending request to " + fullUrl + "...");
            HttpResponse<String> response = client.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
            
            StringBuilder responseText = new StringBuilder();
            responseText.append("Status: ").append(response.statusCode());
            if (response.statusCode() == 401) responseText.append(" (Unauthorized - Check API Token)");
            responseText.append("\n\nHeaders:\n");
            response.headers().map().forEach((k, v) -> responseText.append(k).append(": ").append(v).append("\n"));
            responseText.append("\nBody:\n");
            responseText.append(prettyPrintJson(response.body()));

            responseArea.setText(responseText.toString());

        } catch (IOException | InterruptedException ex) {
            responseArea.setText("REQUEST FAILED:\n" + ex.getMessage());
            ex.printStackTrace();
        }
    }
    
    private void fetchLocalGatewayInfo() {
        new Thread(() -> {
            String ignitionPath = "C:\\Program Files\\Inductive Automation\\Ignition";
            File gatewayXmlFile = new File(ignitionPath, "data/gateway.xml");

            if (!gatewayXmlFile.exists()) {
                Platform.runLater(() -> localInfoArea.setText("Default Ignition directory not found."));
                return;
            }

            Optional<Endpoint> gatewayInfoEndpoint = allEndpointsByTag.getOrDefault("gateway-info", new ArrayList<>())
                .stream()
                .filter(e -> e.method().equalsIgnoreCase("get"))
                .findFirst();

            if (gatewayInfoEndpoint.isEmpty()) {
                Platform.runLater(() -> localInfoArea.setText("Could not find 'gateway-info' endpoint in spec."));
                return;
            }
            String infoPath = gatewayInfoEndpoint.get().path();

            Map<String, Integer> ports = parseGatewayXmlForPorts(gatewayXmlFile);
            int httpsPort = ports.getOrDefault("httpsPort", -1);
            int httpPort = ports.getOrDefault("httpPort", -1);

            boolean connected = tryConnect("https", httpsPort, infoPath);
            if (!connected) {
                connected = tryConnect("http", httpPort, infoPath);
            }

            if (!connected) {
                Platform.runLater(() -> localInfoArea.setText("Could not connect to local gateway.\nIs it running?"));
            }
        }).start();
    }

    private boolean tryConnect(String protocol, int port, String path) {
        if (port == -1) return false;

        String localUrl = String.format("%s://localhost:%d%s", protocol, port, path);
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(localUrl)).timeout(Duration.ofSeconds(5)).build();

        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                JSONParser parser = new JSONParser();
                JSONObject info = (JSONObject) parser.parse(response.body());
                String gatewayName = (String) ((JSONObject)info.get("gateway")).get("name");
                String version = (String) ((JSONObject)info.get("gateway")).get("version");
                String status = (String) ((JSONObject)info.get("redundancy")).get("state");
                
                String infoText = String.format("Name: %s\nVersion: %s\nStatus: %s", gatewayName, version, status);
                Platform.runLater(() -> {
                    localInfoArea.setText(infoText);
                    gatewayUrlField.setText(String.format("%s://localhost:%d", protocol, port));
                });
                return true;
            } else {
                Platform.runLater(() -> localInfoArea.setText("Local gateway found, but request to " + localUrl + " failed with status: " + response.statusCode()));
            }
        } catch (Exception e) {
            // This exception is expected if the port/protocol is wrong, so we don't always show an error.
        }
        return false;
    }

    private Map<String, Integer> parseGatewayXmlForPorts(File xmlFile) {
        Map<String, Integer> ports = new TreeMap<>();
        try {
            DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
            DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
            Document doc = dBuilder.parse(xmlFile);
            doc.getDocumentElement().normalize();

            NodeList nList = doc.getElementsByTagName("entry");

            for (int i = 0; i < nList.getLength(); i++) {
                Element element = (Element) nList.item(i);
                String key = element.getAttribute("key");
                if ("gw.port".equals(key)) {
                    ports.put("httpPort", Integer.parseInt(element.getTextContent()));
                } else if ("gw.ssl.port".equals(key)) {
                    ports.put("httpsPort", Integer.parseInt(element.getTextContent()));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            Platform.runLater(() -> localInfoArea.setText("Error parsing gateway.xml"));
        }
        return ports;
    }
    
    private String prettyPrintJson(String uglyJson) {
        // A more robust pretty-printer would use a library like Gson or Jackson
        // This is a simplified version for demonstration.
        try {
            JSONParser parser = new JSONParser();
            Object jsonObj = parser.parse(uglyJson);
            // Simple JSON doesn't have a built-in pretty printer, so this is a crude manual format.
            return formatJson(jsonObj, 0);
        } catch (ParseException e) {
            return uglyJson; // Not valid JSON, return as is.
        }
    }
     private String prettyPrintJson(JSONObject json) {
        return formatJson(json, 0);
    }
    
    // Manual, recursive pretty-printer for JSON objects
    private String formatJson(Object json, int indentLevel) {
        StringBuilder builder = new StringBuilder();
        String indent = "\t".repeat(indentLevel);
        
        if (json instanceof JSONObject) {
            builder.append("{\n");
            List<Map.Entry<String, Object>> entries = new ArrayList<>(((JSONObject) json).entrySet());
            for (int i = 0; i < entries.size(); i++) {
                Map.Entry<String, Object> entry = entries.get(i);
                builder.append(indent).append("\t\"").append(entry.getKey()).append("\": ");
                builder.append(formatJson(entry.getValue(), indentLevel + 1));
                if (i < entries.size() - 1) {
                    builder.append(",");
                }
                builder.append("\n");
            }
            builder.append(indent).append("}");
        } else if (json instanceof JSONArray) {
             builder.append("[\n");
            List<Object> items = new ArrayList<>((JSONArray) json);
            for (int i = 0; i < items.size(); i++) {
                builder.append(indent).append("\t").append(formatJson(items.get(i), indentLevel + 1));
                if (i < items.size() - 1) {
                    builder.append(",");
                }
                builder.append("\n");
            }
            builder.append(indent).append("]");
        } else if (json instanceof String) {
            builder.append("\"").append(json).append("\"");
        } else {
            builder.append(json);
        }
        return builder.toString();
    }

    public static void main(String[] args) {
        launch(args);
    }
}