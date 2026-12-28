#pragma once
// Only in the test build: plays a script of steps in the window and takes a picture after each.
#include "link.h"
#include <QFile>
#include <QGuiApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQmlExpression>
#include <QQuickWindow>
#include <QTimer>

class Look : public QObject
{
public:
    Look(QQmlApplicationEngine *engine, Link *core) : m_root(engine->rootObjects().first()), m_core(core)
    {
        QFile f(qEnvironmentVariable("EBBFLOW_LOOK")); if (!f.open(QIODevice::ReadOnly)) return;
        m_steps = QJsonDocument::fromJson(f.readAll()).array(); m_to = qEnvironmentVariable("EBBFLOW_PICTURES", ".");
        QTimer::singleShot(600, this, [this] { next(); });
    }
private:
    void next()
    {
        if (m_steps.isEmpty()) { qInfo("look: done"); QGuiApplication::quit(); return; }
        const QJsonObject s = m_steps.takeAt(0).toObject();
        if (s.contains("do")) { QQmlExpression e(qmlContext(m_root), m_root, s["do"].toString()); e.evaluate(); if (e.hasError()) qCritical("look: %s: %s", qPrintable(s["do"].toString()), qPrintable(e.error().toString())); }
        settle(s, 0);
    }
    /// Waits until the core has answered, then for things to stop moving.
    void settle(const QJsonObject &s, int calm)
    {
        QTimer::singleShot(120, this, [this, s, calm] {
            if (m_core->busy()) return settle(s, 0);
            if (calm < s["wait"].toInt(4)) return settle(s, calm + 1);
            if (s.contains("shot")) { const QString to = m_to + "/" + s["shot"].toString() + ".png"; if (!qobject_cast<QQuickWindow *>(m_root)->grabWindow().save(to)) qCritical("look: no picture %s", qPrintable(to)); }
            next();
        });
    }
    QObject *m_root; Link *m_core; QJsonArray m_steps; QString m_to;
};
