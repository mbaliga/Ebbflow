"""A stand-in for the phone's sensor service with a step counter: two steps a second since the phone started. For tests."""
import os, socket, sys, time
import dbus, dbus.service
from dbus.mainloop.glib import DBusGMainLoop
from gi.repository import GLib

DBusGMainLoop(set_as_default=True)
bus = dbus.SystemBus(); name = dbus.service.BusName("com.nokia.SensorService", bus)
began = time.time(); running = set()

class Manager(dbus.service.Object):
    @dbus.service.method("local.SensorManager", "s", "b")
    def loadPlugin(self, plugin): return plugin == "stepcountersensor"
    @dbus.service.method("local.SensorManager", "sx", "i")
    def requestSensor(self, sensor, pid): return 7

class Counter(dbus.service.Object):
    @dbus.service.method("local.StepCounterSensor", "ib", "b")
    def setStandbyOverride(self, session, on): return True
    @dbus.service.method("local.StepCounterSensor", "i", "")
    def start(self, session): running.add(int(session))
    @dbus.service.method("local.StepCounterSensor", "", "(tu)")
    def steps(self):
        count = 1000 + int((time.time() - began) * 2) if 7 in running else 0
        return dbus.Struct((dbus.UInt64(time.time() * 1e6), dbus.UInt32(count)), signature="tu")

Manager(bus, "/SensorManager"); Counter(bus, "/SensorManager/stepcountersensor")
path = "/run/sensord.sock"
if os.path.exists(path): os.unlink(path)
door = socket.socket(socket.AF_UNIX); door.bind(path); os.chmod(path, 0o777); door.listen(); held = []
def came(*_): c, _a = door.accept(); held.append(c); c.send(b"\n"); return True
GLib.io_add_watch(door.fileno(), GLib.IO_IN, came)
print("ready", flush=True); GLib.MainLoop().run()
