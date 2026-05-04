# Personal Finance and Investment Dashboard

This is a simple local web app for my software engineering class project. It uses a Java backend, a browser-based HTML/CSS/JavaScript frontend, and JSON for data exchange.

## Features

- Enter monthly income, expenses, savings APY, initial balance, and projection years.
- Calculate monthly surplus, yearly totals, savings rate, and top 5 spending categories.
- Save and load profile data as JSON files.
- Fetch SPY, DIA, and QQQ market data from the Alpaca REST API.
- Compare projected growth for a savings account and the 3 ETFs, compounded monthly.
- Display charts using Chart.js.

## Run the App

Before running the app, make sure Java 11 or newer is installed:

```powershell
java -version
```

From this project folder, run:

```powershell
.\mvnw.cmd compile exec:java
```

On macOS or Linux, run:

```sh
sh ./mvnw compile exec:java
```

Then open the following in a browser:

```text
http://localhost:8080
```

The first run may take a little longer because the Maven Wrapper downloads Maven, downloads the project dependencies, and compiles the Java code.

To stop the app, either close the terminal or go back to the terminal and press:

```text
Ctrl + C
```

## Alpaca API Setup

The app uses Alpaca's API ID Key and Secret Key (not included on Git).

1. Start the app.
2. Open `http://localhost:8080`.
3. Enter your Alpaca API ID Key and Secret Key in the Alpaca API Setup section.
4. Click **Save API Keys**.
5. Click **Refresh Market Data**.

After entered and saved, the keys are stored locally in:

```text
data/alpaca-credentials.json
```

This file is ignored by Git.

## Project Structure

```text
src/main/java/
  Java backend code

src/main/resources/public/
  Browser frontend files

src/main/resources/public/vendor/
  Local copy of Chart.js

data/
  Local JSON files for API credentials and market data cache
```

## Notes

Files in `data/*.json` are ignored by Git because they may contain local API credentials and old cached market data.

Chart.js is included locally in `src/main/resources/public/vendor`.

Alpaca API credentials are saved locally in `data/alpaca-credentials.json`, and refreshed market data is cached in `data/cached-market-data.json`. These files are not uploaded to GitHub, but are created during runtime when credentials are entered and saved and market data is retrieved.

The investment projections are estimates based on historical ETF returns from the Alpaca API. ETF estimated yearly returns use compound annual growth rate (CAGR) from ~ five years of historical closing prices. They are for demonstration only and are not financial advice!


## Known Issues
When a user enters a string of multiple zeros in an input field, they are all displayed instead of a single zero.

Not all possible cases have been tested for all inputs, so be wary of unexpected behavior with extreme values.
