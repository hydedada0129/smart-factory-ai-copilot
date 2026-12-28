# Data rules

Each rule is tested by `DataRulesTest` (pure logic), `RowWritersTest` (whole files), `ImportApiTest` (uploads),
`DataRulesDatabaseTest` (PostgreSQL behaviour) or `scripts/check-db.sh` (constraints).

## 1. Events that arrive out of order

**Decision: a late event is inserted into history and never changes the current status.**
"Late" means `occurred_at` is older than the latest recorded event for that machine.

Why not reject it: machines buffer events while the network is down, so a late event is normal and true.
Rejecting it would leave a permanent gap in downtime and alarm history. The current status is always the entry
with the latest *event* time, not the latest *arrival*, so accepting late events is safe.

| Late event | Result |
|---|---|
| Status change | Added to history; splits the period it falls into. Current status unchanged |
| Alarm raised, its end is in the same file, no overlap | Added as an ended alarm. It still needs acknowledging |
| Alarm raised, but it overlaps a recorded alarm of the same code | Row rejected: `ALARM_ALREADY_ACTIVE` |
| Alarm raised without an end, and a later alarm of the same code exists | Row rejected: `ALARM_ALREADY_ACTIVE`. When it ended is unknown, so send it together with its end |
| Alarm ended | Ends the active alarm raised at or before that time; if there is none: `NO_ACTIVE_ALARM` |

Two status events with exactly the same time: the one that arrived later wins.
Rows in one file are processed in `occurred_at` order, whatever their order in the file.

## 2. The same key twice

| Key | Same content | Different content |
|---|---|---|
| Event: machine + `event_id` | Duplicate: skipped and counted | Rejected: `EVENT_ID_CONFLICT` |
| Measurement: machine + `recorded_at` | Duplicate: skipped and counted | **Rejected: `MEASUREMENT_CONFLICT`** |
| Lot run: lot + `step_no` | Duplicate: skipped and counted | Rejected: `LOT_RUN_CONFLICT` |
| Lot: `lot_code` | Added to the same lot | Other product or quantity: `LOT_CONFLICT` |

Why a conflicting measurement is rejected rather than overwritten: we cannot know which value is right, and an
overwrite would silently change charts and alarms people already acted on. The first value stays, and the
second is kept in `import_rejections` for an engineer to look at. The backend's database account has no
permission to update measurements, so this holds even if the code is wrong.

Times are compared as moments (`08:00+08:00` equals `00:00Z`), numbers at the stored precision (`66.2` equals `66.20`).

## 3. Timestamps

- Stored as `TIMESTAMPTZ`. A value without an offset is rejected: `MISSING_TIME_ZONE`.
- More than 5 minutes in the future is rejected: `TIMESTAMP_IN_FUTURE`.
- The factory reporting day is 00:00–24:00 **Asia/Taipei** (`FACTORY_TIME_ZONE`).

## 4. Alarm lifecycle

`RAISED → ACKNOWLEDGED → CLEARED`, enforced by the database:

- An alarm can only be cleared after its condition ended (`condition_ended_at`) and not before that time.
- The same alarm code cannot be raised again on a machine until the previous one's condition has ended.
  It may be raised again before a person has cleared the previous one.

## 5. Imports

**`POST /api/imports` is synchronous.** The response is sent when the import has finished, so the uploader
only ever receives a final state.

| State | Meaning | Who can see it | Same file again |
|---|---|---|---|
| `PROCESSING` | An upload request is running | Other requests | 409 `IMPORT_IN_PROGRESS` |
| `COMPLETED` | Every row stored or skipped as a duplicate | Everyone allowed to see the batch | 409 `FILE_ALREADY_IMPORTED` |
| `COMPLETED_WITH_REJECTIONS` | Some rows rejected | Everyone allowed to see the batch | 409 `FILE_ALREADY_IMPORTED` |
| `FAILED` | No factory data stored; if every row was rejected (`NO_VALID_ROWS`), the rows are kept for review | Everyone allowed to see the batch | Allowed |

- **Two people upload the same file at once:** the `PROCESSING` row is committed before any work starts, and a
  unique index on (`import_type`, `file_sha256`) covers every state except `FAILED`. PostgreSQL lets exactly one in.
  The 409 does not reveal who uploaded the other copy.
- **Why an index and not an advisory lock:** the lock would disappear with its connection and leave no trace; the
  row also shows what is running and still protects the file after the import finishes.
- **Backend stops mid-import:** the batch would stay `PROCESSING` and block the file. After 5 minutes, longer than
  any request may run, the next upload of that file marks it `FAILED` (`ABANDONED`) and proceeds. An import may
  only commit its rows if its own batch is still `PROCESSING`, so an abandoned import can never finish late.
- **Different files at the same time** are checked in parallel but stored one after another, so the rules always
  see a settled database. One user can run one import at a time.
