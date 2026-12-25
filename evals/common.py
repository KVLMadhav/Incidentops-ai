"""Shared helpers for the evaluation scripts. Python 3.10+ standard library only."""
import datetime, hashlib, json, os, pathlib, platform, random, subprocess, time, urllib.error, urllib.parse, urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
RUNS = ROOT / "evals" / "runs"
HELD_BACK = 15


class ApiError(Exception):
    def __init__(self, status, body):
        super().__init__(f"HTTP {status} {body.get('code')}: {body.get('message')}")
        self.status, self.code = status, body.get("code")


class Api:
    """Calls the running API as the bootstrap administrator whose login is in the private .env file."""
    def __init__(self, base=None):
        self.base = (base or os.environ.get("BASE_URL", "http://localhost:8080")) + "/api/v1"
        self.email, self.password = setting("BOOTSTRAP_ADMIN_EMAIL"), setting("BOOTSTRAP_ADMIN_PASSWORD")
        self.login()

    def login(self):
        self.token = None
        self.token = self.call("POST", "/auth/login", {"email": self.email, "password": self.password})["accessToken"]

    def call(self, method, path, body=None, query=None, timeout=180, retry_login=True):
        url = self.base + path + ("?" + urllib.parse.urlencode(query) if query else "")
        request = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode())
        request.add_header("Content-Type", "application/json")
        if self.token:
            request.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return json.loads(response.read() or b"null")
        except urllib.error.HTTPError as error:
            if error.code == 401 and self.token and retry_login:  # the access token is short-lived
                self.login()
                return self.call(method, path, body, query, timeout, retry_login=False)
            try:
                details = json.loads(error.read())
            except ValueError:
                details = {}
            raise ApiError(error.code, details) from None


def setting(name):
    if os.environ.get(name):
        return os.environ[name]
    env = ROOT / ".env"
    for line in env.read_text().splitlines() if env.exists() else []:
        if line.startswith(name + "="):
            return line.split("=", 1)[1]
    raise SystemExit(f"{name} is missing: set it or start the stack with scripts/start.sh")


def load_cases(folder):
    folder = pathlib.Path(folder)
    if not (folder / "queries.jsonl").exists():
        raise SystemExit(f"No queries.jsonl in {folder}. Copy the *.example files there and write your own cases (see evals/README.md).")
    runbooks = {p.stem: p.read_text() for p in sorted((folder / "runbooks").glob("*.md"))}
    rows = lambda name: [json.loads(x) for x in (folder / name).read_text().splitlines() if x.strip()] if (folder / name).exists() else []
    queries, incidents = rows("queries.jsonl"), rows("incidents.jsonl")
    for q in queries:
        sections = [x[3:].strip() for x in runbooks.get(q["runbook"], "").splitlines() if x.startswith("## ")]
        if q["section"] not in sections:
            raise SystemExit(f"{q['id']}: section '{q['section']}' does not exist in runbook '{q['runbook']}'")
    digest = hashlib.sha256(json.dumps([runbooks, queries, incidents], sort_keys=True).encode()).hexdigest()[:12]
    return runbooks, queries, incidents, digest


def split(queries):
    """Fixed shuffle: the same 15 queries are always held back, and tuning never sees them."""
    ids = sorted(q["id"] for q in queries)
    random.Random(42).shuffle(ids)
    return set(ids[:HELD_BACK])


def new_team(api, label):
    team = api.call("POST", "/teams", {"name": f"Eval {label} {int(time.time() * 1000)}"})["id"]
    return team


def ingest(api, team, runbooks):
    chunks = 0
    for title, content in runbooks.items():
        chunks += api.call("POST", f"/teams/{team}/knowledge/documents", {"title": title, "sourceType": "RUNBOOK_MARKDOWN", "content": content})["chunkCount"]
    return chunks


def machine():
    cpu = platform.processor()
    try:
        cpu = next(l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name"))
        ram = round(int(open("/proc/meminfo").readline().split()[1]) / 1048576, 1)
    except (OSError, StopIteration):
        ram = None
    return {"cpu": cpu, "cores": os.cpu_count(), "ramGiB": ram, "os": platform.platform(), "where": os.environ.get("RUN_LOCATION", "local")}


def commit():
    try:
        return subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return None


def save(name, data):
    RUNS.mkdir(parents=True, exist_ok=True)
    path = RUNS / f"{name}.json"
    path.write_text(json.dumps(data, indent=1, ensure_ascii=False) + "\n")
    print("saved", path.relative_to(ROOT))
    return path


def now():
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def percentile(values, p):
    """Nearest-rank percentile: the smallest value that at least p percent of the values do not exceed."""
    ordered = sorted(values)
    return ordered[max(0, -(-len(ordered) * p // 100) - 1)] if ordered else None
