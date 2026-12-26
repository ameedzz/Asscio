# Dellivery NDR rescue

Rules-first agent for failed COD deliveries (English, Hinglish, Hindi, Tamil input). Java 21, no dependencies, no LLM.

## Run
    javac -encoding UTF-8 -d out *.java
    java -cp out NdrEngine data/sample_conversations.jsonl   # eval
    java -cp out App                                          # dashboard on :8080

Simulation is the default. `TMS_KEY=... java -cp out App` enables live mode, after checking the API paths in App.java.

## Design
- No customer data goes to any AI service.
- Deterministic Idempotency-Key, retries with backoff, 30 requests/minute limit.
- STOP opts out; one reminder, then handoff; address, slot and return changes need confirmation.

## Limitations
- Rules were tuned on the sample conversations, so its score there overstates real accuracy. Hinglish is answered in English.
- No real chat channel: customer replies are typed in the dashboard.
- State is in memory (only opt-outs persist). No dashboard login.
- Live API paths and payloads are unverified.
