#include "steps.h"
#include <QCoreApplication>
#include <QDBusArgument>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDateTime>
#include <QSettings>
#include <ctime>
#include <functional>

namespace {
const char *SERVICE = "com.nokia.SensorService";
const char *SENSOR = "stepcountersensor";

/// Calls by name. A QDBusInterface would first ask the service to describe itself, which a confined app may not.
void call(QObject *who, const QString &path, const char *face, const char *method, const QVariantList &args, const std::function<void(const QDBusMessage &)> &then = {})
{
    QDBusMessage m = QDBusMessage::createMethodCall(SERVICE, path, face, method); m.setArguments(args);
    auto *w = new QDBusPendingCallWatcher(QDBusConnection::systemBus().asyncCall(m, 5000), who);
    QObject::connect(w, &QDBusPendingCallWatcher::finished, who, [w, then] { w->deleteLater(); if (then) then(w->reply()); });
}

/// Seconds since the phone started. No change of the clock touches it.
qint64 upSince() { timespec t {}; clock_gettime(CLOCK_BOOTTIME, &t); return t.tv_sec; }
}

Steps::Steps(QObject *parent) : QObject(parent)
{
    m_every.setInterval(5 * 60 * 1000); connect(&m_every, &QTimer::timeout, this, &Steps::look);
    connect(&m_socket, &QLocalSocket::readyRead, this, [this] { m_socket.readAll(); }); // the count is asked for, not followed
    begin();
}

void Steps::set(const QString &state) { if (m_state == state) return; m_state = state; emit stateChanged(); }

void Steps::begin()
{
    const QString manager = QStringLiteral("/SensorManager"); const char *face = "local.SensorManager";
    if (!QDBusConnection::systemBus().isConnected()) return set("none");
    call(this, manager, face, "loadPlugin", {QString(SENSOR)}, [=](const QDBusMessage &r) {
        if (r.type() != QDBusMessage::ReplyMessage || !r.arguments().value(0).toBool()) return set("none");
        call(this, manager, face, "requestSensor", {QString(SENSOR), QCoreApplication::applicationPid()}, [=](const QDBusMessage &r) {
            m_session = r.type() == QDBusMessage::ReplyMessage ? r.arguments().value(0).toInt() : -1;
            if (m_session < 0) return set("none");
            m_socket.connectToServer(QStringLiteral("/run/sensord.sock")); m_socket.write(reinterpret_cast<const char *>(&m_session), sizeof m_session); m_socket.flush();
            const QString path = manager + "/" + SENSOR;
            call(this, path, "local.StepCounterSensor", "setStandbyOverride", {m_session, true}); // keep counting with the screen off
            call(this, path, "local.StepCounterSensor", "start", {m_session}, [=](const QDBusMessage &) { m_every.start(); QTimer::singleShot(1500, this, &Steps::look); });
        });
    });
}

void Steps::look()
{
    if (m_session < 0 || m_told) return;
    call(this, QStringLiteral("/SensorManager/") + SENSOR, "local.StepCounterSensor", "steps", {}, [this](const QDBusMessage &r) {
        if (r.type() != QDBusMessage::ReplyMessage || r.arguments().isEmpty()) return;
        const QVariant v = r.arguments().at(0); if (v.userType() != qMetaTypeId<QDBusArgument>()) return;
        quint64 at = 0; quint32 count = 0; const QDBusArgument a = v.value<QDBusArgument>(); a.beginStructure(); a >> at >> count; a.endStructure();
        if (!m_told) told(count);
    });
}

void Steps::told(quint32 count)
{
    if (count == 0) return; // the service says nothing before the chip has spoken
    set("ready");
    QSettings s; const qint64 now = QDateTime::currentMSecsSinceEpoch(), up = upSince(), started = now - up * 1000;
    const qint64 then = s.value("steps/at").toLongLong(), upThen = s.contains("steps/up") ? s.value("steps/up").toLongLong() : qMax<qint64>(0, (then - started) / 1000); const quint32 before = s.value("steps/count").toUInt();
    // Still the same start when the chip and the time since the start both went on, and the last look was after that start by the clock.
    // A clock that was set back or a little forward does not matter.
    const bool same = then > 0 && upThen > 0 && up >= upThen && count >= before && started < then + 120000;
    m_at = now; m_up = up; m_count = count; m_boot = same ? s.value("steps/boot").toString() : QString::number(started);
    if (!same) {
        // Started again since the last look: the chip counts from there, so the whole count is new. At the very first look nothing is.
        if (then <= 0 || started >= now) return kept(true);
        m_told = true; emit walked(started, now, int(count), m_boot, count); return;
    }
    if (count == before) { s.setValue("steps/still", up); return; }
    // Steps are of the time since the last look that found none, unless nobody walks that fast: the chip can speak late.
    qint64 since = upThen; const qint64 still = s.value("steps/still").toLongLong();
    if (still > upThen && still < up && count - before <= (up - still) * 3) since = still;
    m_told = true; emit walked(started + since * 1000, now, int(count - before), m_boot, count);
}

void Steps::kept(bool done)
{
    m_told = false; if (!done) return;
    QSettings s; s.setValue("steps/at", m_at); s.setValue("steps/up", m_up); s.setValue("steps/count", m_count); s.setValue("steps/boot", m_boot);
}
