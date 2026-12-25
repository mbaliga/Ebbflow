"""Puts a finished package where a phone would, loads the confinement Ubuntu Touch gives it (UBports' own templates),
and uses the core and the window from inside. For a throwaway machine with sudo: it writes under /opt.

    confined.py <package.click> <checkout of apparmor-easyprof-ubuntu> <policy version>
"""
import json, os, pathlib, shutil, subprocess, sys, time

click, templates, policy = sys.argv[1], pathlib.Path(sys.argv[2]).resolve() / "data", sys.argv[3]
here = pathlib.Path(__file__).resolve().parent
run = lambda *a, **k: subprocess.run(a, check=True, text=True, **k)
manifest = json.loads(run("dpkg-deb", "-I", click, "manifest", capture_output=True).stdout)
name, version = manifest["name"], manifest["version"]
app = pathlib.Path("/opt/click.ubuntu.com", name, version)
if app.exists(): sys.exit(f"{app} is there already")
run("sudo", "mkdir", "-p", str(app)); run("sudo", "dpkg-deb", "-x", click, str(app))
if not os.path.exists("/usr/share/apparmor/hardware"): run("sudo", "ln", "-s", str(templates / "hardware"), "/usr/share/apparmor/hardware")

groups = json.loads((app / "ebbflow.apparmor").read_text())["policy_groups"]
assert "networking" not in groups, "Ebbflow asks for no network"
profile = f"{name}_ebbflow_{version}"
values = {"APP_PKGNAME": name, "APP_VERSION": version, "APP_APPNAME": "ebbflow", "CLICK_DIR": "/opt/click.ubuntu.com",
          "APP_ID_DBUS": profile.replace(".", "_2e"), "APP_PKGNAME_DBUS": name.replace(".", "_2e")}
made = run("aa-easyprof", "--no-verify", "-t", "ubuntu-sdk", "--policy-vendor=ubuntu", f"--policy-version={policy}",
           f"--templates-dir={templates / 'templates'}", f"--policy-groups-dir={templates / 'policygroups'}", "-p", ",".join(groups),
           f"--profile-name={profile}", *[f"--template-var=@{{{k}}}={v}" for k, v in values.items()], capture_output=True).stdout
run("sudo", "apparmor_parser", "-r", input=made)

home = pathlib.Path.home()
data, cache = home / ".local/share" / name, home / ".cache" / name
handed = cache / "HubIncoming/1"  # where the content hub leaves what another app hands over
for d in (data / "ebbflow", cache / "ebbflow/java", handed): d.mkdir(parents=True, exist_ok=True)
table = run(sys.executable, "-I", str(here / "table.py"), capture_output=True).stdout
(handed / "table.csv").write_text(table)
secret = home / "not-handed-over.csv"; secret.write_text(table)
inside = ["aa-exec", "-p", profile, "--"]

core = subprocess.Popen(inside + [str(app / "core/jre/bin/java"), "-XX:+UseSerialGC", "-Xlog:disable", "-Xlog:all=error:stderr", f"-XX:SharedArchiveFile={app}/core/classes.jsa",
                                  f"-Djava.io.tmpdir={cache}/ebbflow/java", f"-Dorg.sqlite.lib.path={app}/core/native", "-Dorg.sqlite.lib.name=libsqlitejdbc.so", "-cp", f"{app}/core/jars/ebbflow-touch.jar",
                                  "ai.ebbflow.touch.MainKt", str(data / "ebbflow"), str(cache / "ebbflow/core"), str(cache / "HubIncoming")], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
asked = 0
def ask(op, **args):
    global asked; asked += 1; began = time.time()
    core.stdin.write(json.dumps({"id": asked, "op": op, "args": args}) + "\n"); core.stdin.flush()
    line = core.stdout.readline(); assert line, f"the core stopped at {op}"
    said = json.loads(line); assert said["id"] == asked
    print(f"{op:8} {time.time() - began:5.2f} s  {line.strip()[:110]}"); return said

assert "ok" in ask("hello")
assert "no" in ask("look", file=str(secret)), "a file nobody handed over could be read"
assert "ok" in ask("bring", file=str(handed / "table.csv"))
assert not (handed / "table.csv").exists(), "a file that was read was not let go"
for op in ("day", "weeks", "year", "graph", "sources", "habits"): assert "ok" in ask(op), op
assert "ok" in ask("habit", label="Evening walk", how="done", step=1)
assert "ok" in ask("export")  # each new file replaces the one before it
kept = ask("backup", **{"pass": "a long enough phrase"})["ok"]
assert "no" in ask("bring", file=kept["file"], **{"pass": "another phrase"}), "a wrong phrase opened a backup"
assert "ok" in ask("bring", file=kept["file"], **{"pass": "a long enough phrase"})
core.stdin.close(); core.wait(20)

# The window itself, without a screen: it has to start, find its core in the package and stay up.
record = data / "ebbflow/record.db"; before = record.stat().st_mtime_ns
window = subprocess.Popen(inside + [str(app / "ebbflow")], env={**os.environ, "QT_QPA_PLATFORM": "offscreen", "QT_QUICK_BACKEND": "software", "XDG_DATA_HOME": str(home / ".local/share"), "XDG_CACHE_HOME": str(home / ".cache"), "XDG_CONFIG_HOME": str(home / ".config")},
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
time.sleep(12); alive = window.poll() is None
children = run("ps", "--ppid", str(window.pid), "-o", "label=,args=", capture_output=True).stdout if alive else ""
window.terminate(); said = window.communicate(timeout=20)[0]
print("window:", said[-1500:]); print(children[:300])
assert alive, "the window did not stay up"
assert "MainKt" in children and profile in children, "the window's core is not running, or not confined"
secret.unlink(); print("All of it works inside the confinement.")
