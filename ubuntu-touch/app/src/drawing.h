#pragma once
#include <QColor>
#include <QPainterPath>
#include <QQuickPaintedItem>
#include <QVariant>
#include <functional>

/// Every figure in the app. `kind` says which, `figure` holds the core's own numbers for it.
/// Things are told apart by texture and place; colour only ever repeats what those say.
class Drawing : public QQuickPaintedItem
{
    Q_OBJECT
    Q_PROPERTY(QString kind MEMBER m_kind NOTIFY changed)
    Q_PROPERTY(QVariant figure READ figure WRITE setFigure NOTIFY changed)
    Q_PROPERTY(QVariant extra MEMBER m_extra NOTIFY changed)
    Q_PROPERTY(QString chosen MEMBER m_chosen NOTIFY changed)
    Q_PROPERTY(QColor ink MEMBER m_ink NOTIFY changed)
    Q_PROPERTY(QColor paper MEMBER m_paper NOTIFY changed)
    Q_PROPERTY(QColor glow MEMBER m_glow NOTIFY changed)
    Q_PROPERTY(QColor accent MEMBER m_accent NOTIFY changed)
    Q_PROPERTY(qreal unit MEMBER m_unit NOTIFY changed)
    Q_PROPERTY(qreal textScale MEMBER m_textScale NOTIFY changed)

public:
    explicit Drawing(QQuickItem *parent = nullptr);
    void paint(QPainter *p) override;
    QVariant figure() const { return m_figure; }
    void setFigure(const QVariant &v);
    /// What is at a point of the graph: its id, or nothing.
    Q_INVOKABLE QString hit(qreal x, qreal y);

signals:
    void changed();

protected:
    void geometryChanged(const QRectF &now, const QRectF &before) override;

private:
    struct Cell { QString id, label; QPointF at; QPainterPath shape; QRectF room; int links = 0, texture = 0; bool alive = true; };
    void spread(QPainter *p);
    void columns(QPainter *p);
    void lanes(QPainter *p);
    void hours(QPainter *p);
    void strip(QPainter *p);
    void grid(QPainter *p);
    void year(QPainter *p);
    void swatch(QPainter *p);
    void cell(QPainter *p);
    void strength(QPainter *p);
    void plan(QPainter *p);
    void graph(QPainter *p);
    void grow();
    void box(QPainter *p, const QVariantList &b, bool upright, qreal middle, qreal half, const std::function<qreal(qreal)> &at, const QColor &c, int texture);
    void fill(QPainter *p, const QRectF &r, int texture, QColor c);
    void fill(QPainter *p, const QPainterPath &shape, int texture, QColor c);
    void today(QPainter *p, QPointF at);
    qreal u(qreal n) const { return n * m_unit; }
    QColor faded(qreal a) const { QColor c = m_ink; c.setAlphaF(a); return c; }
    QFont letters(qreal size) const;

    QString m_kind, m_chosen;
    QVariant m_figure, m_extra;
    QColor m_ink = Qt::white, m_paper = Qt::black, m_glow = Qt::green, m_accent = Qt::blue;
    qreal m_unit = 1, m_textScale = 1;
    QVector<Cell> m_cells;
    bool m_grown = false;
};
