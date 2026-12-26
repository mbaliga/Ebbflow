#include "drawing.h"
#include "link.h"
#include "steps.h"
#include <QFile>
#include <QFontDatabase>
#include <QGuiApplication>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QSettings>
#include <QStandardPaths>
#include <QTimeZone>
#ifdef LOOK
#include "look.h"
#endif

/// What the window needs to know about the phone it is on.
class Phone : public QObject
{
    Q_OBJECT
    Q_PROPERTY(bool dark READ dark NOTIFY changed)
    Q_PROPERTY(bool touch READ touch CONSTANT)
    Q_PROPERTY(QString version READ version CONSTANT)
public:
    using QObject::QObject;
    /// The phone's own light or dark, which a confined app may read.
    bool dark() const
    {
        QFile f(QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + "/lomiri-ui-toolkit/theme.ini");
        return !f.open(QIODevice::ReadOnly) || f.readAll().contains("Dark");
    }
    bool touch() const { return qEnvironmentVariableIsSet("GRID_UNIT_PX"); }
    QString version() const { return QStringLiteral(VERSION); }
    Q_INVOKABLE qreal unit() const { const qreal g = qEnvironmentVariable("GRID_UNIT_PX").toDouble(); return g > 0 ? g / 8 : 1; }
    Q_INVOKABLE QString zone() const { return QString::fromLatin1(QTimeZone::systemTimeZoneId()); }
    Q_INVOKABLE QVariant get(const QString &key, const QVariant &none) const { return QSettings().value(key, none); }
    Q_INVOKABLE void put(const QString &key, const QVariant &v) { QSettings().setValue(key, v); }
    /// A picked file as a path, or nothing when it is not a file here.
    Q_INVOKABLE QString path(const QUrl &url) const { return url.isLocalFile() ? url.toLocalFile() : QString(); }
signals:
    void changed();
};

int main(int argc, char **argv)
{
    QCoreApplication::setAttribute(Qt::AA_EnableHighDpiScaling, !qEnvironmentVariableIsSet("GRID_UNIT_PX"));
    QGuiApplication app(argc, argv);
    // Everything the app writes goes under the package's name: a confined app has no other folder.
    QCoreApplication::setOrganizationName(QStringLiteral(PACKAGE)); QCoreApplication::setApplicationName(QStringLiteral("ebbflow"));
    QGuiApplication::setApplicationDisplayName(QStringLiteral("Ebbflow")); QSettings::setDefaultFormat(QSettings::IniFormat);
    for (const char *w : {"Light", "Regular", "Medium"}) QFontDatabase::addApplicationFont(QStringLiteral(":/fonts/HyleGroteskPlus-%1.ttf").arg(w));
    app.setFont(QFont(QStringLiteral("Hyle Grotesk Plus")));

    qmlRegisterType<Drawing>("Ebbflow", 1, 0, "Drawing");
    Phone phone; Link core; Steps steps;
    QObject::connect(&app, &QGuiApplication::applicationStateChanged, &phone, [&](Qt::ApplicationState s) { if (s == Qt::ApplicationActive) emit phone.changed(); steps.look(); });
    QQmlApplicationEngine engine;
    engine.rootContext()->setContextProperty("Phone", &phone);
    engine.rootContext()->setContextProperty("Core", &core);
    engine.rootContext()->setContextProperty("Steps", &steps);
    engine.load(QUrl(QStringLiteral("qrc:/qml/Main.qml")));
    if (engine.rootObjects().isEmpty()) return 1;
#ifdef LOOK
    Look look(&engine, &core);
#endif
    return app.exec();
}
#include "main.moc"
