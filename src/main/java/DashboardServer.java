import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/*
 * This class starts the local web server
 * It has two main jobs:
 * 1. Send the HTML/CSS/JavaScript files to the browser
 * 2. Receive JSON inputs from the browser and send calculated values back in JSON
 */
public class DashboardServer {
    private static final int PORT = 8080;
    private static final int TOP_SPENDING_CATEGORY_COUNT = 5;
    private static final List<String> ETF_SYMBOLS = List.of("SPY", "DIA", "QQQ");
    private static final Path DATA_FOLDER = Path.of("data");
    private static final Path ALPACA_CREDENTIALS_FILE = DATA_FOLDER.resolve("alpaca-credentials.json");
    private static final Path MARKET_CACHE_FILE = DATA_FOLDER.resolve("cached-market-data.json");
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);

        // The browser frontend sends budget data here when the Analyze button is clicked
        server.createContext("/api/analyze", DashboardServer::handleAnalyze);

        // These routes are used for Alpaca credentials and market data
        server.createContext("/api/settings/alpaca", DashboardServer::handleAlpacaSettings);
        server.createContext("/api/market/refresh", DashboardServer::handleMarketRefresh);
        server.createContext("/api/market", DashboardServer::handleMarketCache);

        // All normal browser file requests, like /index.html or /styles.css, come here
        server.createContext("/", DashboardServer::serveStaticFile);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();

        System.out.println("Personal Finance Dashboard is running at http://localhost:" + PORT);
    }

    /*
     * This endpoint lets the browser check whether API credentials are saved,
     * and lets the user save credentials from the setup form
     */
    private static void handleAlpacaSettings(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();

        if ("GET".equalsIgnoreCase(method)) {
            JSONObject response = new JSONObject()
                    .put("hasCredentials", hasAlpacaCredentials());

            sendText(exchange, 200, response.toString(2), "application/json");
            return;
        }

        if ("PUT".equalsIgnoreCase(method)) {
            saveAlpacaCredentials(exchange);
            return;
        }

        sendText(exchange, 405, "Method not allowed", "text/plain");
    }

    // Saves Alpaca credentials locally, but never sends the secret key back to the browser
    private static void saveAlpacaCredentials(HttpExchange exchange) throws IOException {
        try {
            String requestText = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JSONObject request = new JSONObject(requestText);
            String keyId = request.optString("keyId", "").trim();
            String secretKey = request.optString("secretKey", "").trim();

            if (keyId.isEmpty() || secretKey.isEmpty()) {
                throw new IllegalArgumentException("Both Alpaca fields are required.");
            }

            JSONObject credentials = new JSONObject()
                    .put("keyId", keyId)
                    .put("secretKey", secretKey);

            Files.createDirectories(DATA_FOLDER);
            Files.writeString(ALPACA_CREDENTIALS_FILE, credentials.toString(2), StandardCharsets.UTF_8);

            JSONObject response = new JSONObject()
                    .put("hasCredentials", true)
                    .put("message", "Alpaca credentials saved locally.");

            sendText(exchange, 200, response.toString(2), "application/json");
        } catch (Exception error) {
            JSONObject response = new JSONObject()
                    .put("error", "The Alpaca credentials could not be saved.");

            sendText(exchange, 400, response.toString(2), "application/json");
        }
    }

    // Loads cached market data if it exists
    private static void handleMarketCache(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method not allowed", "text/plain");
            return;
        }

        if (!Files.exists(MARKET_CACHE_FILE)) {
            JSONObject response = new JSONObject()
                    .put("message", "No cached market data was found yet.");

            sendText(exchange, 404, response.toString(2), "application/json");
            return;
        }

        String cachedText = Files.readString(MARKET_CACHE_FILE, StandardCharsets.UTF_8);
        sendText(exchange, 200, cachedText, "application/json");
    }

    /*
     * Calls Alpaca's Market Data API for current and historical ETF data
     * This is the main REST API part of the project
     */
    private static void handleMarketRefresh(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method not allowed", "text/plain");
            return;
        }

        try {
            JSONObject credentials = loadAlpacaCredentials();
            JSONObject marketData = fetchAlpacaMarketData(credentials);

            Files.createDirectories(DATA_FOLDER);
            Files.writeString(MARKET_CACHE_FILE, marketData.toString(2), StandardCharsets.UTF_8);

            sendText(exchange, 200, marketData.toString(2), "application/json");
        } catch (Exception error) {
            JSONObject response = new JSONObject()
                    .put("error", error.getMessage());

            if (Files.exists(MARKET_CACHE_FILE)) {
                String cachedText = Files.readString(MARKET_CACHE_FILE, StandardCharsets.UTF_8);
                response.put("cachedMarketData", new JSONObject(cachedText));
            }

            sendText(exchange, 400, response.toString(2), "application/json");
        }
    }

    private static boolean hasAlpacaCredentials() {
        try {
            JSONObject credentials = loadAlpacaCredentials();
            return !credentials.optString("keyId").isBlank()
                    && !credentials.optString("secretKey").isBlank();
        } catch (Exception error) {
            return false;
        }
    }

    private static JSONObject loadAlpacaCredentials() throws IOException {
        if (!Files.exists(ALPACA_CREDENTIALS_FILE)) {
            throw new IOException("Please save your Alpaca API credentials first.");
        }

        String credentialsText = Files.readString(ALPACA_CREDENTIALS_FILE, StandardCharsets.UTF_8);
        return new JSONObject(credentialsText);
    }

    private static JSONObject fetchAlpacaMarketData(JSONObject credentials) throws Exception {
        JSONObject latestBars = alpacaGet(credentials, "/bars/latest",
                "symbols=" + urlEncode(String.join(",", ETF_SYMBOLS)) + "&feed=iex");

        LocalDate endDate = LocalDate.now().minusDays(1);
        LocalDate startDate = endDate.minusYears(5);

        JSONObject historicalBars = alpacaGet(credentials, "/bars",
                "symbols=" + urlEncode(String.join(",", ETF_SYMBOLS))
                        + "&timeframe=1Day"
                        + "&start=" + startDate
                        + "&end=" + endDate
                        + "&feed=iex"
                        + "&adjustment=all"
                        + "&limit=10000");

        JSONArray funds = new JSONArray();

        for (String symbol : ETF_SYMBOLS) {
            JSONObject latestBar = latestBars.getJSONObject("bars").optJSONObject(symbol);
            JSONArray bars = historicalBars.getJSONObject("bars").optJSONArray(symbol);

            if (latestBar == null || bars == null || bars.length() == 0) {
                continue;
            }

            funds.put(summarizeFund(symbol, latestBar, bars));
        }

        if (funds.length() == 0) {
            throw new IOException("Alpaca returned no ETF market data.");
        }

        return new JSONObject()
                .put("source", "Alpaca Market Data API")
                .put("feed", "iex")
                .put("symbols", new JSONArray(ETF_SYMBOLS))
                .put("refreshedAt", java.time.Instant.now().toString())
                .put("funds", funds);
    }

    private static JSONObject alpacaGet(JSONObject credentials, String path, String queryString) throws Exception {
        String url = "https://data.alpaca.markets/v2/stocks" + path + "?" + queryString;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("APCA-API-KEY-ID", credentials.optString("keyId"))
                .header("APCA-API-SECRET-KEY", credentials.optString("secretKey"))
                .GET()
                .build();

        HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Alpaca request failed with status " + response.statusCode() + ".");
        }

        return new JSONObject(response.body());
    }

    private static JSONObject summarizeFund(String symbol, JSONObject latestBar, JSONArray historicalBars) {
        JSONObject firstBar = historicalBars.getJSONObject(0);
        JSONObject lastBar = historicalBars.getJSONObject(historicalBars.length() - 1);

        JSONObject previousBar;
        if (historicalBars.length() >= 2) {
            previousBar = historicalBars.getJSONObject(historicalBars.length() - 2);
        } else {
            previousBar = lastBar;
        }

        double latestPrice = latestBar.optDouble("c", lastBar.optDouble("c", 0));
        double previousClose = previousBar.optDouble("c", latestPrice);
        double firstClose = firstBar.optDouble("c", latestPrice);
        double lastHistoricalClose = lastBar.optDouble("c", latestPrice);
        double estimatedAnnualReturn = estimatedYearlyReturn(firstClose, lastHistoricalClose, historicalBars.length());
        double dailyChangePercent;

        if (previousClose == 0) {
            dailyChangePercent = 0;
        } else {
            dailyChangePercent = (latestPrice - previousClose) / previousClose;
        }

        return new JSONObject()
                .put("symbol", symbol)
                .put("name", fundName(symbol))
                .put("latestPrice", roundMoney(latestPrice))
                .put("dailyChange", roundMoney(latestPrice - previousClose))
                .put("dailyChangePercent", dailyChangePercent)
                .put("estimatedAnnualReturn", estimatedAnnualReturn)
                .put("historicalStartDate", firstBar.optString("t"))
                .put("historicalEndDate", lastBar.optString("t"))
                .put("historicalBarCount", historicalBars.length());
    }

    /*
     * Estimates the average yearly return from the first and last historical closing prices
     * This is the CAGR, or compound annual growth rate
     */
    private static double estimatedYearlyReturn(double firstClose, double lastClose, int numberOfTradingDays) {
        if (firstClose <= 0 || lastClose <= 0) {
            return 0;
        }

        // There are about 252 stock market trading days in one year
        double years = numberOfTradingDays / 252.0;

        if (years < 1.0) {
            years = 1.0;
        }
        
        // CAGR calculation for accurate yearly growth
        double totalGrowth = lastClose / firstClose;
        return Math.pow(totalGrowth, 1.0 / years) - 1.0;
    }

    private static String fundName(String symbol) {
        if (symbol.equals("SPY")) {
            return "SPDR S&P 500 ETF";
        }

        if (symbol.equals("DIA")) {
            return "SPDR Dow Jones Industrial Average ETF";
        }

        if (symbol.equals("QQQ")) {
            return "Invesco QQQ Nasdaq-100 ETF";
        }

        return symbol;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /*
     * /api/analyze is a small REST-style endpoint
     * The frontend sends a JSON budget profile, and this method returns JSON results
     */
    private static void handleAnalyze(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method not allowed", "text/plain");
            return;
        }

        try {
            // Read the JSON text that came from JavaScript's fetch() call
            String requestText = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JSONObject profile = new JSONObject(requestText);
            JSONObject analysis = analyzeProfile(profile);

            sendText(exchange, 200, analysis.toString(2), "application/json");
        } catch (Exception error) {
            JSONObject response = new JSONObject()
                    .put("error", "The server could not analyze the submitted JSON.");

            sendText(exchange, 400, response.toString(2), "application/json");
        }
    }

    /*
     * Main finance calculation method
     * Pulls income and expense values from the JSON, calculates totals, then builds a new JSON object for the browser to display
     */
    private static JSONObject analyzeProfile(JSONObject profile) {
        JSONObject income = profile.optJSONObject("income");
        JSONObject expenses = profile.optJSONObject("expenses");
        JSONObject savings = profile.optJSONObject("savings");

        if (income == null) {
            income = new JSONObject();
        }
        if (expenses == null) {
            expenses = new JSONObject();
        }
        if (savings == null) {
            savings = new JSONObject();
        }

        double totalIncome = totalOf(income);
        double totalExpenses = totalOf(expenses);
        double monthlySurplus = totalIncome - totalExpenses;
        double savingsRate;

        if (totalIncome == 0) {
            savingsRate = 0;
        } else {
            savingsRate = monthlySurplus / totalIncome;
        }

        // JSONObject is like a map/dictionary: each name points to one value
        JSONObject totals = new JSONObject()
                .put("totalIncome", roundMoney(totalIncome))
                .put("totalExpenses", roundMoney(totalExpenses))
                .put("monthlySurplus", roundMoney(monthlySurplus))
                .put("yearlyIncome", roundMoney(totalIncome * 12))
                .put("yearlyExpenses", roundMoney(totalExpenses * 12))
                .put("yearlySurplus", roundMoney(monthlySurplus * 12))
                .put("savingsRate", savingsRate);

        JSONArray warnings = new JSONArray();
        if (totalIncome <= 0) {
            warnings.put("Enter at least one income amount so the savings rate can be calculated.");
        }
        if (monthlySurplus < 0) {
            warnings.put("Your expenses are higher than your income for this month.");
        }

        return new JSONObject()
                .put("totals", totals)
                .put("topCategories", topExpenseCategories(expenses))
                .put("projectionScenarios", projectionScenarios(savings, monthlySurplus))
                .put("warnings", warnings);
    }

    // Adds every number in a JSON object. This works for both income and expenses
    private static double totalOf(JSONObject values) {
        double total = 0;

        for (String key : values.keySet()) {
            total += numberFrom(values, key);
        }

        return total;
    }

    /*
     * Builds the projection scenarios for the chart
     * Savings always appears. ETF scenarios appear after market data has been refreshed
     * This keeps the page useful even before the user gets data from the Alpaca API
     */
    private static JSONArray projectionScenarios(JSONObject savings, double monthlySurplus) {
        double initialBalance = numberFrom(savings, "initialBalance");
        double monthlyContribution = Math.max(0, monthlySurplus);
        int projectionYears = wholeNumberFrom(savings, "projectionYears", 0, 40);
        double savingsAnnualRate = numberFrom(savings, "apyPercent") / 100.0;

        JSONArray scenarios = new JSONArray();
        scenarios.put(projectionScenario("Savings Account", savingsAnnualRate, initialBalance,
                monthlyContribution, projectionYears));

        JSONArray cachedFunds = cachedMarketFunds();
        for (int index = 0; index < cachedFunds.length(); index++) {
            JSONObject fund = cachedFunds.getJSONObject(index);
            String label = fund.optString("symbol") + " ETF";
            double estimatedAnnualReturn = fund.optDouble("estimatedAnnualReturn", 0);

            scenarios.put(projectionScenario(label, estimatedAnnualReturn, initialBalance,
                    monthlyContribution, projectionYears));
        }

        return scenarios;
    }

    /*
     * Builds a year-by-year projection line
     * The same basic formula is used for savings and ETFs, but each scenario gets a different estimated yearly return rate
     */
    private static JSONObject projectionScenario(String label, double annualRate, double initialBalance,
                                                 double monthlyContribution, int projectionYears) {
        JSONArray projection = new JSONArray();
        double balance = initialBalance;

        // Convert the yearly return into a simple monthly rate assuming the user invests monthly
        double monthlyRate = annualRate / 12.0;

        projection.put(new JSONObject()
                .put("year", 0)
                .put("balance", roundMoney(balance)));

        for (int month = 1; month <= projectionYears * 12; month++) {
            // Each month, the existing balance grows first, then the monthly surplus is added
            balance = (balance * (1 + monthlyRate)) + monthlyContribution;

            if (month % 12 == 0) {
                projection.put(new JSONObject()
                        .put("year", month / 12)
                        .put("balance", roundMoney(balance)));
            }
        }

        return new JSONObject()
                .put("label", label)
                .put("annualRate", annualRate)
                .put("points", projection);
    }

    // Reads ETF return estimates from the cached market data file if it exists
    // If the user has not refreshed market data yet, this returns an empty list
    private static JSONArray cachedMarketFunds() {
        try {
            if (!Files.exists(MARKET_CACHE_FILE)) {
                return new JSONArray();
            }

            String cachedText = Files.readString(MARKET_CACHE_FILE, StandardCharsets.UTF_8);
            JSONObject cachedMarketData = new JSONObject(cachedText);
            JSONArray funds = cachedMarketData.optJSONArray("funds");

            if (funds == null) {
                return new JSONArray();
            }

            return funds;
        } catch (Exception error) {
            return new JSONArray();
        }
    }

    // Sorts expenses from largest to smallest and keeps only the top five
    private static JSONArray topExpenseCategories(JSONObject expenses) {
        List<String> categoryKeys = new ArrayList<>(expenses.keySet());

        categoryKeys.sort((first, second) ->
                Double.compare(numberFrom(expenses, second), numberFrom(expenses, first)));

        JSONArray topCategories = new JSONArray();
        int count = Math.min(TOP_SPENDING_CATEGORY_COUNT, categoryKeys.size());

        for (int index = 0; index < count; index++) {
            String key = categoryKeys.get(index);

            topCategories.put(new JSONObject()
                    .put("name", labelFor(key))
                    .put("amount", roundMoney(numberFrom(expenses, key))));
        }

        return topCategories;
    }

    // Gets a number from JSON. Bad, missing, or negative values are treated as zero
    private static double numberFrom(JSONObject object, String key) {
        double value = object.optDouble(key, 0);

        if (!Double.isFinite(value) || value < 0) {
            return 0;
        }

        return value;
    }

    // Reads a whole number from JSON and keeps it inside a reasonable range
    private static int wholeNumberFrom(JSONObject object, String key, int minimum, int maximum) {
        int value = (int) Math.round(numberFrom(object, key));

        if (value < minimum) {
            return minimum;
        }
        if (value > maximum) {
            return maximum;
        }

        return value;
    }

    // Keeps money values at two decimal places
    private static double roundMoney(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    // Turns internal JSON names into nicer labels for the page
    private static String labelFor(String name) {
        if (name.equals("rentOrMortgage")) {
            return "Rent";
        }

        if (name.equals("debtPayments")) {
            return "Debt";
        }

        if (name.equals("otherExpenses")) {
            return "Other";
        }

        return splitCamelCase(name);
    }

    // Changes a name like "sideIncome" into "Side Income"
    private static String splitCamelCase(String name) {
        if (name.isEmpty()) {
            return name;
        }

        String result = "";

        for (int index = 0; index < name.length(); index++) {
            char currentLetter = name.charAt(index);

            if (index == 0) {
                result = result + Character.toUpperCase(currentLetter);
            } else if (Character.isUpperCase(currentLetter)) {
                result = result + " " + currentLetter;
            } else {
                result = result + currentLetter;
            }
        }

        return result;
    }

    /*
     * Serves files from src/main/resources/public after Maven copies them
     * For example, the browser asks for /app.js and this method returns public/app.js
     */
    private static void serveStaticFile(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();

        if (path.equals("/")) {
            path = "/index.html";
        }

        // This keeps browser requests from reaching files outside the public folder
        if (path.contains("..")) {
            sendText(exchange, 400, "Bad request", "text/plain");
            return;
        }

        String resourcePath = "/public" + path;

        try (InputStream stream = DashboardServer.class.getResourceAsStream(resourcePath)) {
            if (stream == null) {
                sendText(exchange, 404, "Not found", "text/plain");
                return;
            }

            byte[] response = stream.readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", contentTypeFor(path));
            exchange.sendResponseHeaders(200, response.length);

            try (OutputStream body = exchange.getResponseBody()) {
                body.write(response);
            }
        }
    }

    // Sends plain text or JSON responses back to the browser
    private static void sendText(HttpExchange exchange, int statusCode, String text, String contentType)
            throws IOException {
        byte[] response = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, response.length);

        try (OutputStream body = exchange.getResponseBody()) {
            body.write(response);
        }
    }

    // Helps the browser understand whether a file is HTML, CSS, or JavaScript
    private static String contentTypeFor(String path) {
        if (path.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (path.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (path.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }

        return "application/octet-stream";
    }
}
