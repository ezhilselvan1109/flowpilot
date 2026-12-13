# பணியோட்ட இயந்திர விவரக்குறிப்பு (Workflow Engine Specification)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Workflow Engine விவரக்குறிப்பு  
**ஆவண எண் (Document ID):** DOC-301  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-இன் மைய `WorkflowEngine` எவ்வாறு task DAG-ஐ வரிசைப்படுத்தி இயக்குகிறது, execution modes, conditional transitions, timeouts, pause/resume/stop, checkpoint recovery, மற்றும் duplicate submission protection ஆகியவற்றை எவ்வாறு செயல்படுத்துகிறது என்பதை implementation-ready தரத்தில் விவரிப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`flowpilot-engine` மற்றும் `workflows/*.yaml` வரையறைகளுக்குப் பொருந்தும்.

---

## 1. Sequential & Dependency-Aware Execution

1. `TaskManager` அனைத்து task கோப்புகளையும் படித்து DAG உருவாக்குகிறது.
2. `WorkflowEngine` Kahn's Topological Sort அடிப்படையில் deterministic வரிசையைத் தீர்மானிக்கிறது (tie-breaker: Phase order + `TASK-XXX` numeric order).
3. ஒரு பணியின் அனைத்து `dependencies` பணிகளும் `COMPLETED` (அல்லது நிபந்தனைப்படி `SKIPPED`) நிலையில் இருந்தால் மட்டுமே அப்பணி `PENDING → READY` ஆக மாறும்.
4. Sequential default: ஒரே சமயத்தில் 1 பணி (`max_parallel_tasks: 1`) மட்டுமே இயங்கும்; இதனால் workspace file conflicts தவிர்க்கப்படுகின்றன.

## 2. Execution Modes (`MANUAL`, `AUTOMATIC`, `HYBRID`)

| Mode | நடத்தை (Behavior) |
| :--- | :--- |
| **`MANUAL`** | ஒவ்வொரு `READY` பணியும் `WAITING_FOR_APPROVAL` நிலைக்குச் சென்று மனித ஒப்புதல் பெற்ற பின்பே `SUBMITTED` ஆகும். |
| **`AUTOMATIC`** | `READY` பணிகள் ஒப்புதலின்றி நேராக `SUBMITTED → RUNNING` ஆகும்; சரிபார்ப்பு pass ஆனால் அடுத்த பணி தானாகத் தொடங்கும். |
| **`HYBRID`** | Task-இன் `execution_mode: MANUAL`, `priority: CRITICAL`, அல்லது workflow policy-இல் குறிக்கப்பட்ட sensitive tags/phases இருந்தால் மட்டும் `WAITING_FOR_APPROVAL`; மற்றவை தானாக இயங்கும். |

## 3. Conditional Transitions

Workflow மற்றும் task-களில் கீழ்க்காணும் நிபந்தனை மாற்றங்கள் ஆதரிக்கப்படுகின்றன:
- `on_success`: அடுத்த `READY` பணிக்குச் செல்லுதல் (default: `NEXT_IN_DAG`).
- `on_failure`: `RETRY` (if `attempt < max_retries`) அல்லது `PAUSE_FOR_INTERVENTION` அல்லது `STOP_WORKFLOW`.
- `on_timeout`: `CANCEL_AND_RETRY` அல்லது `PAUSE_FOR_INTERVENTION`.
- `skip_if`: குறிப்பிட்ட predicate (எ.கா: `env.SKIP_OPTIONAL == true` அல்லது முந்தைய artifact ஏற்கனவே checksum-உடன் உள்ளது) உண்மையானால் `READY → SKIPPED`.

## 4. Timeout Handling

- ஒவ்வொரு பணിക്കും `timeout_seconds` (workflow default: எ.கா. `900s`) இருக்கும்.
- Timeout முடிந்தால் `WorkflowEngine` உடனடியாக `AgentRouter.cancel(handle)` அழைத்து agent subprocess/SDK turn-ஐ நிறுத்தும் (`SIGTERM` -> grace period `5s` -> `SIGKILL`), பின்னர் `FAILED` வழியாக `RetryAndRecoveryEngine`-க்கு அனுப்பும்.

## 5. Pause, Resume, Stop & Checkpoint Recovery

- **Pause (`flowpilot pause`):** நடப்பில் உள்ள பணி பாதுகாப்பாக current step/verification முடிந்தவுடன் அடுத்த பணியைத் தொடங்காமல் `WorkflowRun` நிலையை `PAUSED` என SQLite-இல் சேமிக்கும்.
- **Stop (`flowpilot stop`):** Active agent handle-க்கு cancel அனுப்பி, lease lock-ஐ விடுவித்து `STOPPED` எனப் பதிவு செய்யும்.
- **Resume (`flowpilot resume`):** SQLite-இல் உள்ள கடைசி checkpoint-ஐ ஏற்றி:
  - `COMPLETED` பணிகள் தவிர்க்கப்படும்.
  - Stale `RUNNING` / `SUBMITTED` பணிகள் duplicate submission இன்றி சரிபார்க்கப்படும்.
  - `PAUSED_FOR_INTERVENTION` பணி பயனர் சரிசெய்த பிறகு `READY` நிலைக்கு மீட்கப்படும்.

## 6. Duplicate Submission Protection (இரட்டைச் சமர்ப்பிப்புத் தடுப்பு)

1. **Run-Level Lease Lock:** `workflow_runs.lease_owner` + `lease_expires_at` மூலம் ஒரே run-ஐ இரு CLI process-கள் ஒரே நேரத்தில் இயக்குவது தடுக்கப்படும்.
2. **Attempt-Level Idempotency Key:** `execution_attempts.idempotency_key` (`<runId>:<taskId>:<attempt>`) SQLite `UNIQUE` constraint கொண்டு insert செய்த பிறகே `AgentAdapter.submit()` அழைக்கப்படும்.

---

## ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- அனைத்து 3 execution modes, conditional transitions, timeout cancellation, pause/resume/stop மற்றும் idempotency விதிகள் தெளிவான transition guards உடன் ஆவணப்படுத்தப்பட்டிருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Task Lifecycle விவரக்குறிப்பு](02-TASK-LIFECYCLE-SPEC.md)
- [Verification & Recovery விவரக்குறிப்பு](03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [தரவுத்தள வடிவமைப்பு](../02-architecture/05-DATABASE-DESIGN.md)
