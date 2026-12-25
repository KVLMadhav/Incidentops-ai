# Browser walkthrough

Recorded 2026-12-25T07:36Z by `scripts/demo/walkthrough.mjs` in real Chrome against the Docker stack (GitHub Actions runner (ubuntu-latest)).
Result: **4 of 11 steps passed**. JavaScript errors on the page: 0.

Setup outside the browser: the team and its service were created through the API, because the UI has no screen for that.
An alert does not open an incident by itself. A person creates the incident and links the alert; later alerts with the same grouping labels join it automatically.

## 1. Log in as the administrator

Dashboard shows 0 incidents for the new team. (1.9 s)

![Step 1](demo/01.png)

## 2. Shorten the SEV1 acknowledge deadline to 5 seconds, so a breach happens during the demo

SEV1 policy version 2 is active; version 1 is kept. (0.3 s)

![Step 2](demo/02.png)

## 3. Submit an alert

**FAILED** after 30.3 s: `locator.waitFor: Timeout 30000ms exceeded.`

![Step 3](demo/03.png)

## 4. Create an incident from that alert

**FAILED** after 30.2 s: `locator.selectOption: Timeout 30000ms exceeded.`

![Step 4](demo/04.png)

## 5. Let the acknowledge deadline pass

**FAILED** after 60.1 s: `locator.waitFor: Timeout 60000ms exceeded.`

![Step 5](demo/05.png)

## 6. See the escalation in the team inbox

**FAILED** after 30.1 s: `locator.waitFor: Timeout 30000ms exceeded.`

![Step 6](demo/06.png)

## 7. Add a runbook

Saved version 1 with 5 chunks.. (0.2 s)

![Step 7](demo/07.png)

## 8. Search it

score 0.714 · keyword 0.400 · vector 0.524. (0.1 s)

![Step 8](demo/08.png)

## 9. Acknowledge and start investigating

**FAILED** after 30.1 s: `locator.click: Timeout 30000ms exceeded.`

![Step 9](demo/09.png)

## 10. Run the investigation (fake provider)

**FAILED** after 30.1 s: `locator.click: Timeout 30000ms exceeded.`

![Step 10](demo/10.png)

## 11. Mitigate, resolve and close

**FAILED** after 30.1 s: `locator.click: Timeout 30000ms exceeded.`

![Step 11](demo/11.png)
