// The app starts with a blank profile so all summary values begin at zero
const defaultProfile = {
    income: {
        paycheck: 0,
        sideIncome: 0,
        otherIncome: 0
    },
    expenses: {
        rentOrMortgage: 0,
        groceries: 0,
        utilities: 0,
        transportation: 0,
        insurance: 0,
        subscriptions: 0,
        entertainment: 0,
        debtPayments: 0,
        otherExpenses: 0
    },
    savings: {
        apyPercent: 0,
        initialBalance: 0,
        projectionYears: 5
    }
};

// These formatters are helpers that turn plain numbers into money and percent text
const moneyFormatter = new Intl.NumberFormat("en-US", {
    style: "currency",
    currency: "USD"
});

const percentFormatter = new Intl.NumberFormat("en-US", {
    style: "percent",
    maximumFractionDigits: 1
});

let expenseChart;
let projectionChart;

// This runs after the HTML page has fully loaded
document.addEventListener("DOMContentLoaded", () => {
    const fileInput = document.getElementById("profileFileInput");

    fillForm(defaultProfile);
    analyzeProfile();

    document.getElementById("analyzeButton").addEventListener("click", () => analyzeProfile());
    document.getElementById("resetButton").addEventListener("click", () => {
        fillForm(defaultProfile);
        analyzeProfile();
    });

    document.getElementById("loadProfileButton").addEventListener("click", () => {
        fileInput.click();
    });

    document.getElementById("saveProfileButton").addEventListener("click", () => {
        saveProfile();
    });

    document.getElementById("saveAlpacaButton").addEventListener("click", () => {
        saveAlpacaCredentials();
    });

    fileInput.addEventListener("change", () => {
        loadSelectedProfile(fileInput);
    });

    document.getElementById("refreshMarketButton").addEventListener("click", () => {
        refreshMarketData();
    });

    checkAlpacaCredentials();
    loadCachedMarketData();
});

// Loads a profile JSON file selected by the user in the browser file picker
function loadSelectedProfile(fileInput) {
    const file = fileInput.files[0];

    if (!file) {
        return;
    }

    const reader = new FileReader();

    reader.addEventListener("load", () => {
        try {
            const profile = JSON.parse(reader.result);
            fillForm(profile);
            analyzeProfile();
        } catch (error) {
            window.alert("That file could not be loaded. Please choose a valid profile JSON file.");
        }

        // Resetting this lets the user load the same file again if they want
        fileInput.value = "";
    });

    reader.addEventListener("error", () => {
        window.alert("The browser could not read that file.");
        fileInput.value = "";
    });

    reader.readAsText(file);
}

// Saves the current form values as a JSON file chosen by the user
async function saveProfile() {
    const profile = readProfileFromForm();
    const profileText = JSON.stringify(profile, null, 2);

    try {
        await saveWithFilePicker(profileText);
    } catch (error) {
        if (error.name === "AbortError") {
            return;
        }

        downloadProfile(profileText);
    }
}

// Modern browsers like Chrome and Edge show a Save As window
async function saveWithFilePicker(profileText) {
    if (!window.showSaveFilePicker) {
        throw new Error("Save file picker is not supported by this browser.");
    }

    const fileHandle = await window.showSaveFilePicker({
        suggestedName: "personal-finance-profile.json",
        types: [
            {
                description: "JSON profile file",
                accept: {
                    "application/json": [".json"]
                }
            }
        ]
    });

    const writable = await fileHandle.createWritable();
    await writable.write(profileText);
    await writable.close();
}

// Fallback for browsers that do not support showSaveFilePicker
function downloadProfile(profileText) {
    const blob = new Blob([profileText], { type: "application/json" });
    const downloadUrl = URL.createObjectURL(blob);
    const link = document.createElement("a");

    link.href = downloadUrl;
    link.download = "personal-finance-profile.json";
    link.click();

    URL.revokeObjectURL(downloadUrl);
}

// Checks whether Alpaca credentials are already saved locally
async function checkAlpacaCredentials() {
    try {
        const response = await fetch("/api/settings/alpaca");
        const data = await response.json();

        document.getElementById("alpacaStatus").textContent = data.hasCredentials
            ? "API keys are saved locally."
            : "API keys are not saved yet.";
    } catch (error) {
        document.getElementById("alpacaStatus").textContent = "Start the Java server to check API keys.";
    }
}

// Sends the user's Alpaca keys to Java backend so they can be saved in a local file
async function saveAlpacaCredentials() {
    const keyId = document.getElementById("alpacaKeyId").value.trim();
    const secretKey = document.getElementById("alpacaSecretKey").value.trim();

    if (!keyId || !secretKey) {
        document.getElementById("alpacaStatus").textContent = "Enter both Alpaca API fields before saving.";
        return;
    }

    try {
        const response = await fetch("/api/settings/alpaca", {
            method: "PUT",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({ keyId, secretKey })
        });

        const data = await response.json();

        if (!response.ok) {
            throw new Error(data.error || "The API keys could not be saved.");
        }

        document.getElementById("alpacaKeyId").value = "";
        document.getElementById("alpacaSecretKey").value = "";
        document.getElementById("alpacaStatus").textContent = "API keys are saved locally.";
    } catch (error) {
        document.getElementById("alpacaStatus").textContent = error.message;
    }
}

// Loads cached market data if Java has already saved data from Alpaca
async function loadCachedMarketData() {
    try {
        const response = await fetch("/api/market");

        if (!response.ok) {
            return;
        }

        const marketData = await response.json();
        renderMarketData(marketData);
        analyzeProfile();
    } catch (error) {
        // No cache yet
    }
}

// Asks Java to call Alpaca and refresh the ETF market data
async function refreshMarketData() {
    document.getElementById("alpacaStatus").textContent = "Refreshing market data from Alpaca...";

    try {
        const response = await fetch("/api/market/refresh", {
            method: "POST"
        });

        const data = await response.json();

        if (!response.ok) {
            if (data.cachedMarketData) {
                renderMarketData(data.cachedMarketData);
                document.getElementById("alpacaStatus").textContent = `${data.error} Showing cached market data instead.`;
                return;
            }

            throw new Error(data.error || "Market data refresh failed.");
        }

        renderMarketData(data);
        document.getElementById("alpacaStatus").textContent = "Market data refreshed from Alpaca.";
        analyzeProfile();
    } catch (error) {
        document.getElementById("alpacaStatus").textContent = error.message;
    }
}

// Displays current price, daily change, and rough estimated yearly return for each ETF
function renderMarketData(marketData) {
    for (const fund of marketData.funds) {
        const symbol = fund.symbol.toLowerCase();
        const price = document.getElementById(`${symbol}Price`);
        const details = document.getElementById(`${symbol}Details`);
        const change = signedMoney(fund.dailyChange);
        const changePercent = signedPercent(fund.dailyChangePercent);
        const annualReturn = percentFormatter.format(fund.estimatedAnnualReturn);

        price.textContent = moneyFormatter.format(fund.latestPrice);
        details.textContent = `${change} today (${changePercent}); est. yearly return ${annualReturn}`;
    }
}

// Adds a plus sign for positive market changes
function signedMoney(value) {
    const sign = value > 0 ? "+" : "";
    return sign + moneyFormatter.format(value);
}

function signedPercent(value) {
    const sign = value > 0 ? "+" : "";
    return sign + percentFormatter.format(value);
}

// Copies values from a profile object into the form fields
function fillForm(profile) {
    setValue("paycheckIncome", profile.income.paycheck);
    setValue("sideIncome", profile.income.sideIncome);
    setValue("otherIncome", profile.income.otherIncome);

    setValue("rentExpense", profile.expenses.rentOrMortgage);
    setValue("groceriesExpense", profile.expenses.groceries);
    setValue("utilitiesExpense", profile.expenses.utilities);
    setValue("transportationExpense", profile.expenses.transportation);
    setValue("insuranceExpense", profile.expenses.insurance);
    setValue("subscriptionsExpense", profile.expenses.subscriptions);
    setValue("entertainmentExpense", profile.expenses.entertainment);
    setValue("debtExpense", profile.expenses.debtPayments);
    setValue("otherExpense", profile.expenses.otherExpenses);

    setValue("savingsApy", profile.savings.apyPercent);
    setValue("initialBalance", profile.savings.initialBalance);
    setValue("projectionYears", profile.savings.projectionYears);
}

/*
 * Sends the current form data to the Java backend
 * The idea is: JavaScript sends JSON input to backend, Java backend calculates, and then JavaScript uses the JSON response to update the page
 */
async function analyzeProfile() {
    const profile = readProfileFromForm();

    try {
        const response = await fetch("/api/analyze", {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify(profile)
        });

        if (!response.ok) {
            throw new Error("The Java server could not analyze the profile.");
        }

        const analysis = await response.json();
        renderAnalysis(profile, analysis);
    } catch (error) {
        document.getElementById("jsonPreview").textContent = JSON.stringify({
            error: "Could not reach the Java backend. Start the server with .\\mvnw.cmd exec:java."
        }, null, 2);
    }
}

// Builds the JSON object that gets sent to Java
function readProfileFromForm() {
    return {
        income: {
            paycheck: readNumber("paycheckIncome"),
            sideIncome: readNumber("sideIncome"),
            otherIncome: readNumber("otherIncome")
        },
        expenses: {
            rentOrMortgage: readNumber("rentExpense"),
            groceries: readNumber("groceriesExpense"),
            utilities: readNumber("utilitiesExpense"),
            transportation: readNumber("transportationExpense"),
            insurance: readNumber("insuranceExpense"),
            subscriptions: readNumber("subscriptionsExpense"),
            entertainment: readNumber("entertainmentExpense"),
            debtPayments: readNumber("debtExpense"),
            otherExpenses: readNumber("otherExpense")
        },
        savings: {
            apyPercent: readNumber("savingsApy"),
            initialBalance: readNumber("initialBalance"),
            projectionYears: Math.max(0, Math.round(readNumber("projectionYears")))
        }
    };
}

// Updates the result cards, top category list, charts, and JSON preview
function renderAnalysis(profile, analysis) {
    const totals = analysis.totals;

    document.getElementById("totalIncome").textContent = moneyFormatter.format(totals.totalIncome);
    document.getElementById("totalExpenses").textContent = moneyFormatter.format(totals.totalExpenses);
    document.getElementById("monthlySurplus").textContent = moneyFormatter.format(totals.monthlySurplus);
    document.getElementById("savingsRate").textContent = percentFormatter.format(totals.savingsRate);

    renderTopCategories(analysis.topCategories);
    renderExpenseChart(profile.expenses);
    updateProjectionHeading(profile.savings.projectionYears);
    renderProjectionChart(analysis.projectionScenarios);
    renderProjectionSummary(analysis.projectionScenarios);

    document.getElementById("jsonPreview").textContent = JSON.stringify({
        sentToJava: profile,
        receivedFromJava: analysis
    }, null, 2);
}

// Displays the top spending categories returned by Java
function renderTopCategories(categories) {
    const list = document.getElementById("topCategories");
    list.innerHTML = "";

    for (const category of categories) {
        const item = document.createElement("li");
        item.textContent = `${category.name}: ${moneyFormatter.format(category.amount)}`;
        list.appendChild(item);
    }
}

// Draws an expense chart with Chart.js so spending categories are easier to compare
function renderExpenseChart(expenses) {
    const labels = Object.keys(expenses).map(labelFor);
    const amounts = Object.values(expenses);
    const canvas = document.getElementById("expenseChart");

    if (expenseChart) {
        expenseChart.destroy();
    }

    expenseChart = new Chart(canvas, {
        type: "bar",
        data: {
            labels,
            datasets: [
                {
                    label: "Monthly Expense",
                    data: amounts,
                    backgroundColor: "#138a55"
                }
            ]
        },
        options: {
            indexAxis: "y",
            responsive: true,
            maintainAspectRatio: false,
            plugins: {
                legend: {
                    display: false
                },
                tooltip: {
                    callbacks: {
                        label: (context) => moneyFormatter.format(context.raw)
                    }
                }
            },
            scales: {
                x: {
                    ticks: {
                        callback: (value) => moneyFormatter.format(value)
                    }
                },
                y: {
                    ticks: {
                        autoSkip: false
                    }
                }
            }
        }
    });
}

/*
 * Draws the savings account and ETF projections returned by Java
 * Java calculates the balances, and Chart.js turns those numbers into lines
 */
function renderProjectionChart(scenarios) {
    const canvas = document.getElementById("projectionChart");
    const firstScenario = scenarios[0];
    const labels = firstScenario.points.map((point) => `Year ${point.year}`);
    const colors = ["#2563eb", "#138a55", "#b7791f", "#be123c"];
    const datasets = [];

    for (let index = 0; index < scenarios.length; index++) {
        const scenario = scenarios[index];
        const color = colors[index % colors.length];

        datasets.push({
            label: scenario.label,
            data: scenario.points.map((point) => point.balance),
            borderColor: color,
            backgroundColor: color,
            fill: false,
            tension: 0.25
        });
    }

    if (projectionChart) {
        projectionChart.destroy();
    }

    projectionChart = new Chart(canvas, {
        type: "line",
        data: {
            labels,
            datasets
        },
        options: {
            responsive: true,
            maintainAspectRatio: false,
            plugins: {
                tooltip: {
                    callbacks: {
                        label: (context) => moneyFormatter.format(context.raw)
                    }
                }
            },
            scales: {
                y: {
                    ticks: {
                        callback: (value) => moneyFormatter.format(value)
                    }
                }
            }
        }
    });
}

// Updates the projection heading so it matches the number of years in the form
function updateProjectionHeading(projectionYears) {
    const heading = document.getElementById("projectionHeading");
    heading.textContent = `Savings vs ETF Projection: ${projectionYears} years`;
}

// Shows the final projected balance for each line in the projection chart
// This makes the chart easier to understand at a glance
function renderProjectionSummary(scenarios) {
    const summary = document.getElementById("projectionSummary");
    summary.innerHTML = "";

    for (const scenario of scenarios) {
        const finalPoint = scenario.points[scenario.points.length - 1];
        const card = document.createElement("div");
        const label = document.createElement("span");
        const value = document.createElement("strong");

        label.textContent = scenario.label;
        value.textContent = moneyFormatter.format(finalPoint.balance);

        card.append(label, value);
        summary.appendChild(card);
    }
}

function readNumber(inputId) {
    const value = Number(document.getElementById(inputId).value);

    // Simple input validation, empty or invalid fields count as 0 so the page keeps working while the user edits
    if (!Number.isFinite(value) || value < 0) {
        return 0;
    }

    return value;
}

// A tiny helper so fillForm() stays easier to read
function setValue(inputId, value) {
    document.getElementById(inputId).value = value;
}

// Converts names for variables like "rentOrMortgage" into labels like "Rent" to be displayed
function labelFor(camelCaseName) {
    const labels = {
        rentOrMortgage: "Rent",
        debtPayments: "Debt",
        otherExpenses: "Other"
    };

    if (labels[camelCaseName]) {
        return labels[camelCaseName];
    }

    return camelCaseName
        .replace(/([A-Z])/g, " $1")
        .replace(/^./, (letter) => letter.toUpperCase());
}
