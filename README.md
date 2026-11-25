# MoneyTracker

Private, on-device AI personal finance tracker for Android (Kotlin + Jetpack Compose + Cloud Firestore + SQLite).

## Architecture
- **System 1 (On-Device AI + Local SQLite):** Scans historical & live Indian bank/UPI/credit card SMS locally using **Google Gemini Nano (ML Kit GenAI)** or **MediaPipe GenAI (Qwen 2.5 0.5B)** with multi-currency FX-to-INR conversion, Available-Limit protection, promo filtering, and 5-SMS interactive calibration.
- **System 2 (Delta Engine & Multi-Agent Insights):** Detects duplicates, large outliers, recurring subscriptions, and monthly spend drift via Analyst, Auditor, and Advisor agents + interactive Ledger Q&A.
- **Mint-Inspired Compose UI:** Month switcher, 6-month trend chart, Fixed vs. Lifestyle split, color-coded Indian household categories, and persistent local SQLite + Cloud Firestore sync.
