#include "link.h"
#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QJSEngine>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStandardPaths>
#include <QtQml>

Link::Link(QObject *parent) : QObject(parent)
{
    m_core.setProcessChannelMode(QProcess::ForwardedErrorChannel);
    connect(&m_core, &QProcess::readyReadStandardOutput, this, &Link::read);
    connect(&m_core, QOverload<int, QProcess::ExitStatus>::of(&QProcess::finished), this, &Link::ended);
    connect(&m_core, &QProcess::errorOccurred, this, [this](QProcess::ProcessError e) { if (e == QProcess::FailedToStart) ended(); });
    start();
}

Link::~Link()
{
    m_core.disconnect(this);
    m_core.closeWriteChannel(); // the core finishes what it is writing and leaves
    if (!m_core.waitForFinished(3000)) m_core.kill();
}

void Link::start()
{
    const QString here = QCoreApplication::applicationDirPath(), own = here + "/core";
    const QString data = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation), cache = QStandardPaths::writableLocation(QStandardPaths::CacheLocation);
    QDir().mkpath(data); QDir().mkpath(cache + "/core"); QDir().mkpath(cache + "/java");
    const QString jars = qEnvironmentVariable("EBBFLOW_JARS", own + "/jars");
    QStringList args {
        // A small, quiet Java: one collector, no files outside the app's own folders, errors on the error channel.
        "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-Xss512k", "-XX:MaxRAMPercentage=20", "-XX:-UsePerfData", "-Xlog:disable", "-Xlog:all=error:stderr",
        "-Djava.io.tmpdir=" + cache + "/java", "-Dfile.encoding=UTF-8"};
    if (QFile::exists(own + "/classes.jsa")) args << "-XX:SharedArchiveFile=" + own + "/classes.jsa";
    if (QFile::exists(own + "/native/libsqlitejdbc.so")) args << "-Dorg.sqlite.lib.path=" + own + "/native" << "-Dorg.sqlite.lib.name=libsqlitejdbc.so";
    args << "-cp" << jars + "/ebbflow-touch.jar" << "ai.ebbflow.touch.MainKt" << data << cache + "/core";
    // SQLite writes the whole record anew after a delete: in the app's own folder, not in the little there is in memory.
    QProcessEnvironment around = QProcessEnvironment::systemEnvironment(); around.insert("SQLITE_TMPDIR", cache + "/java"); m_core.setProcessEnvironment(around);
    m_part.clear();
    m_core.start(qEnvironmentVariable("EBBFLOW_JAVA", own + "/jre/bin/java"), args);
}

void Link::ask(const QString &op, const QVariantMap &args, const QJSValue &then)
{
    if (m_core.state() == QProcess::NotRunning) start();
    const int id = ++m_last; const bool was = busy();
    m_waiting.insert(id, then); if (!was) emit busyChanged();
    m_core.write(QJsonDocument(QJsonObject {{"id", id}, {"op", op}, {"args", QJsonObject::fromVariantMap(args)}}).toJson(QJsonDocument::Compact) + '\n');
}

void Link::read()
{
    m_part += m_core.readAllStandardOutput();
    for (int end; (end = m_part.indexOf('\n')) >= 0;) {
        const QJsonObject said = QJsonDocument::fromJson(m_part.left(end)).object(); m_part.remove(0, end + 1);
        answer(said["id"].toInt(), said["ok"].toVariant(), said["no"].toString());
    }
}

void Link::ended() { const auto ids = m_waiting.keys(); for (int id : ids) answer(id, {}, QStringLiteral("broken")); }

void Link::answer(int id, const QVariant &ok, const QString &no)
{
    if (!m_waiting.contains(id)) return;
    QJSValue then = m_waiting.take(id); if (!busy()) emit busyChanged();
    if (!then.isCallable()) return;
    QJSEngine *js = qjsEngine(this); if (!js) return;
    const QJSValue r = then.call({no.isEmpty() ? js->toScriptValue(ok) : QJSValue(QJSValue::NullValue), no});
    if (r.isError()) qWarning("ebbflow: %s (%s:%d)", qPrintable(r.toString()), qPrintable(r.property("fileName").toString()), r.property("lineNumber").toInt());
}
