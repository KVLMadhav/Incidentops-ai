# Browser walkthrough

Recorded 2026-12-25T07:42Z by `scripts/demo/walkthrough.mjs` in real Chrome against the Docker stack (GitHub Actions runner (ubuntu-latest)).
Result: **11 of 11 steps passed**. JavaScript errors on the page: 0.

Setup outside the browser: the team and its service were created through the API, because the UI has no screen for that.
An alert does not open an incident by itself. A person creates the incident and links the alert; later alerts with the same grouping labels join it automatically.

## 1. Log in as the administrator

Dashboard shows 0 incidents for the new team. (1.8 s)

![Step 1](demo/01.png)

## 2. Shorten the SEV1 acknowledge deadline to 5 seconds, so a breach happens during the demo

SEV1 policy version 2 is active; version 1 is kept. (0.4 s)

![Step 2](demo/02.png)

## 3. Submit an alert

The alert is listed. (0.5 s)

![Step 3](demo/03.png)

## 4. Create an incident from that alert

Incident is OPEN and linked to the alert. (0.4 s)

![Step 4](demo/04.png)

## 5. Let the acknowledge deadline pass

The scheduler recorded one breach; the timeline shows it. (15.5 s)

![Step 5](demo/05.png)

## 6. See the escalation in the team inbox

The breach travelled outbox -> Kafka -> consumer -> inbox. (15.5 s)

![Step 6](demo/06.png)

## 7. Add a runbook

Saved version 1 with 5 chunks.. (0.2 s)

![Step 7](demo/07.png)

## 8. Search it

score 0.714 · keyword 0.400 · vector 0.524. (0.2 s)

![Step 8](demo/08.png)

## 9. Acknowledge and start investigating

OPEN -> ACKNOWLEDGED -> INVESTIGATING. (0.5 s)

![Step 9](demo/09.png)

## 10. Run the investigation (fake provider)

The page labels the output as fake and lists the cited runbook sections. This shows the wiring, not the quality of a model. (0.3 s)

![Step 10](demo/10.png)

## 11. Mitigate, resolve and close

MITIGATED -> RESOLVED -> CLOSED, each with an audit entry. (0.9 s)

![Step 11](demo/11.png)
