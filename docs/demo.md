# Demo: two minutes, one outage

Shows one digest, a second run that sends nothing, and a mail outage that loses nothing. Everything
runs locally in Docker, against real public job boards. The commands are the same in PowerShell and
bash.

## Before you present

From a clean clone. The first time, this downloads about 1.5 GB (mostly Grafana) and builds the image.

```powershell
git clone https://github.com/salmanfs815/job-posting-watcher.git
cd job-posting-watcher
cp watchlist.example.yml watchlist.yml
docker compose --profile observability up --build -d otel-lgtm mailpit watcher-otel
```

That starts everything and does the first run. Check that a digest is waiting at
<http://localhost:8025>, then open <http://localhost:3000/d/job-posting-watcher> in a second tab
(user and password `admin`, if it asks) and set the time range to the last 15 minutes.

The log lines are JSON. For readable ones, put this line in a file called `.env`:

```text
LOGGING_STRUCTURED_FORMAT_CONSOLE=
```

## The script

**0:00 The problem.** *"Many careers pages are backed by public JSON APIs. This job reads them every
three hours and tells me once about each new posting that fits."*

**0:15 One digest.** Show the email in Mailpit. *"Three boards on three different systems, one email.
It is capped at ten postings, so a first run doesn't flood me."*

**0:30 Run it again.**

```powershell
docker compose run --rm watcher-otel
```

No second email. *"Nothing changed, so nothing is sent. Changes are detected by comparing a hash of
the fields a job seeker cares about."* (If a company posted a job in the last few minutes, you get an
email with just that one.)

**0:50 Break the mail server.** Stop it, then make the watcher forget one board so that it has
something new to send.

```powershell
docker compose stop mailpit
docker compose exec postgres psql -U watcher -d watcher -c "delete from posting where platform = 'lever'"
docker compose run --rm watcher-otel
docker compose exec postgres psql -U watcher -d watcher -c "select status, attempts, count(*) from outbox group by 1, 2"
```

The query shows `PENDING` rows with one attempt. *"Each posting and its 'to send' note were saved in
one transaction. The email failed, the notes did not get lost."*

**1:20 Fix it.**

```powershell
docker compose start mailpit
docker compose run --rm watcher-otel
```

One new email arrives, and the same query shows no `PENDING` rows. *"No manual replay. The next run
picks up where the last one stopped."* If nothing arrives, the retry was not due yet (5 to 6 seconds
after the failure): run it again.

**1:40 What happened.** Refresh the dashboard: the retried and delivered events are in "Outbox events
by outcome". Click a trace to see each board fetch and each delivery. *"In Azure this is a scheduled
job that costs nothing: it exists for under a minute, eight times a day."*

## Optional: feeding the assistant

A stub stands in for the [assistant](https://github.com/salmanfs815/ai-job-app-assist). The watcher
only pushes what is new to it, so clear the demo first. **`down -v` deletes the local demo
database.**

```powershell
docker compose --profile observability down -v
docker compose --profile assistant-stub up --build -d assistant-stub watcher-assistant-stub
```

<http://localhost:8089/__admin/requests> lists the signed requests the watcher sent.

## Clean up

```powershell
docker compose --profile observability --profile assistant-stub down -v
```

## If something goes wrong

| You see | Do this |
|---|---|
| `port is already allocated` | Something else uses 5432, 8025, 1025, 3000, 4317 or 4318. Stop it, or change the left-hand port in `docker-compose.yml`. |
| `watchlist.yml` is a folder | Docker created it because the file was missing. Delete it and repeat the `cp` step. |
| No digest | `docker compose logs watcher-otel`. A board that is down is reported and skipped; the others still arrive. |
| An empty dashboard | Widen the time range. Metrics arrive once, at the end of each run. |
