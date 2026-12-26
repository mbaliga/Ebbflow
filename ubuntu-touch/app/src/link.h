#pragma once
#include <QHash>
#include <QJSValue>
#include <QObject>
#include <QProcess>
#include <QVariantMap>

/// The wire to the core: one question a line, one answer a line. The core is a child process that ends with the app.
class Link : public QObject
{
    Q_OBJECT
    Q_PROPERTY(bool busy READ busy NOTIFY busyChanged)

public:
    explicit Link(QObject *parent = nullptr);
    ~Link() override;
    bool busy() const { return !m_waiting.isEmpty(); }
    /// `then(answer, code)`: the answer, or null and why not.
    Q_INVOKABLE void ask(const QString &op, const QVariantMap &args = {}, const QJSValue &then = {});

signals:
    void busyChanged();

private:
    void start();
    void read();
    void ended();
    void answer(int id, const QVariant &ok, const QString &no);

    QProcess m_core;
    QHash<int, QJSValue> m_waiting;
    QByteArray m_part;
    int m_last = 0;
};
