#pragma once
#include <QLocalSocket>
#include <QObject>
#include <QTimer>

/// The phone's own step counter, through the sensor service, on phones that offer it.
///
/// The chip counts from the moment the phone started. Ebbflow looks at the count while it is open and when it is
/// opened again, and keeps the difference between two looks with the time between them. It asks for nothing else.
class Steps : public QObject
{
    Q_OBJECT
    Q_PROPERTY(QString state READ state NOTIFY stateChanged) // looking, none, ready
public:
    explicit Steps(QObject *parent = nullptr);
    QString state() const { return m_state; }
    Q_INVOKABLE void look();
    /// Whether the last stretch was dealt with. If it was not, the same steps come again at the next look.
    Q_INVOKABLE void kept(bool done);

signals:
    void stateChanged();
    /// [count] steps between two times. [total] is what the chip says since the phone started, and [boot] which start that was.
    void walked(double from, double until, int count, const QString &boot, double total);

private:
    void set(const QString &state);
    void begin();
    void told(quint32 count);

    QString m_state = QStringLiteral("looking");
    QLocalSocket m_socket;
    QTimer m_every;
    int m_session = -1;
    bool m_told = false;           // a stretch is with the record
    qint64 m_at = 0, m_up = 0; quint32 m_count = 0; QString m_boot; // the look it ends with
};
