#include "drawing.h"
#include <QHash>
#include <QJSValue>
#include <QSet>
#include <QPainter>
#include <QPainterPath>
#include <QtMath>
#include <cmath>
#include <functional>

namespace {
qreal num(const QVariant &v, qreal none = qQNaN()) { bool ok = false; const qreal n = v.toDouble(&ok); return ok && !v.isNull() && v.userType() != QMetaType::Nullptr ? n : none; }
QVariantMap map(const QVariant &v) { return v.toMap(); }
QVariantList list(const QVariant &v) { return v.toList(); }

/// A closed path through the middles of its sides, so its corners are round and its sides nearly straight: a plant cell.
QPainterPath rounded(const QPolygonF &side, qreal keep = 0.72)
{
    QPainterPath path; const int n = side.size();
    for (int i = 0; i < n; ++i) {
        const QPointF a = side[i], b = side[(i + 1) % n], c = side[(i + 2) % n];
        const QPointF into = a + (b - a) * (0.5 + keep / 2), out = b + (c - b) * (0.5 - keep / 2);
        if (i == 0) path.moveTo(into); else path.lineTo(into);
        path.quadTo(b, out);
    }
    path.closeSubpath();
    return path;
}
}

Drawing::Drawing(QQuickItem *parent) : QQuickPaintedItem(parent)
{
    setAntialiasing(true);
    connect(this, &Drawing::changed, this, [this] { m_grown = false; update(); });
}

void Drawing::setFigure(const QVariant &v) { m_figure = v.userType() == qMetaTypeId<QJSValue>() ? v.value<QJSValue>().toVariant() : v; emit changed(); }
void Drawing::geometryChanged(const QRectF &now, const QRectF &before) { m_grown = false; QQuickPaintedItem::geometryChanged(now, before); update(); }

QFont Drawing::letters(qreal size) const { QFont f(QStringLiteral("Hyle Grotesk Plus")); f.setPixelSize(qMax(1, qRound(u(size) * m_textScale))); return f; }

void Drawing::paint(QPainter *p)
{
    p->setRenderHint(QPainter::Antialiasing);
    static const QHash<QString, void (Drawing::*)(QPainter *)> how {
        {"spread", &Drawing::spread}, {"columns", &Drawing::columns}, {"lanes", &Drawing::lanes}, {"hours", &Drawing::hours}, {"strip", &Drawing::strip},
        {"grid", &Drawing::grid}, {"swatch", &Drawing::swatch}, {"cell", &Drawing::cell}, {"strength", &Drawing::strength}, {"graph", &Drawing::graph}, {"year", &Drawing::year}, {"plan", &Drawing::plan}};
    if (const auto f = how.value(m_kind)) (this->*f)(p);
}

// Textures: solid, hatch, dots, cross, lines, checks. The same six, in the same order, as Ebbflow on Android.

void Drawing::fill(QPainter *p, const QRectF &r, int texture, QColor c) { QPainterPath path; path.addRect(r); fill(p, path, texture, c); }

void Drawing::fill(QPainter *p, const QPainterPath &shape, int texture, QColor c)
{
    const QRectF r = shape.boundingRect(); if (r.width() <= 0 || r.height() <= 0) return;
    texture = ((texture % 6) + 6) % 6;
    p->save(); p->setClipPath(shape, Qt::IntersectClip);
    if (texture == 0) { p->fillPath(shape, c); p->restore(); return; }
    QColor wash = c; wash.setAlphaF(c.alphaF() * 0.16); p->fillPath(shape, wash);
    const qreal gap = u(5); QPen pen(c, u(1.1)); p->setPen(pen); p->setBrush(Qt::NoBrush);
    // Counted from the item's corner, so a texture runs on from one stretch to the next.
    const auto first = [](qreal from, qreal step) { return std::floor(from / step) * step; };
    if (texture == 1 || texture == 3) for (qreal x = first(r.left() - r.height(), gap); x < r.right() + r.height(); x += gap) {
        p->drawLine(QPointF(x, r.bottom()), QPointF(x + r.height(), r.top())); if (texture == 3) p->drawLine(QPointF(x, r.top()), QPointF(x + r.height(), r.bottom())); }
    if (texture == 2) { p->setPen(Qt::NoPen); p->setBrush(c); int row = 0; for (qreal y = first(r.top(), gap * 0.8); y < r.bottom() + gap; y += gap * 0.8, ++row) for (qreal x = first(r.left(), gap) + (int(std::lround(y / (gap * 0.8))) % 2 ? gap / 2 : 0); x < r.right() + gap; x += gap) p->drawEllipse(QPointF(x, y), u(1.05), u(1.05)); }
    if (texture == 4) for (qreal y = first(r.top(), gap * 0.7); y < r.bottom() + gap; y += gap * 0.7) p->drawLine(QPointF(r.left(), y), QPointF(r.right(), y));
    if (texture == 5) { p->setPen(Qt::NoPen); p->setBrush(c); const qreal s = gap * 0.6; for (qreal x = first(r.left(), 2 * s); x < r.right() + s; x += 2 * s) for (qreal y = first(r.top(), 2 * s); y < r.bottom() + s; y += 2 * s) { p->drawRect(QRectF(x, y, s, s)); p->drawRect(QRectF(x + s, y + s, s, s)); } }
    p->restore();
}

void Drawing::today(QPainter *p, QPointF at)
{
    QColor halo = m_glow; halo.setAlphaF(0.25); p->setPen(Qt::NoPen);
    p->setBrush(halo); p->drawEllipse(at, u(9), u(9)); p->setBrush(m_paper); p->drawEllipse(at, u(6), u(6)); p->setBrush(m_glow); p->drawEllipse(at, u(4.6), u(4.6));
}

void Drawing::box(QPainter *p, const QVariantList &b, bool upright, qreal middle, qreal half, const std::function<qreal(qreal)> &at, const QColor &c, int texture)
{
    const auto point = [&](qreal along, qreal across) { return upright ? QPointF(middle + across, along) : QPointF(along, middle + across); };
    qreal v[5]; for (int i = 0; i < 5; ++i) v[i] = at(num(b[i]));
    p->setPen(QPen(c, u(1.3))); p->setBrush(Qt::NoBrush);
    p->drawLine(point(v[0], 0), point(v[1], 0)); p->drawLine(point(v[3], 0), point(v[4], 0));
    p->drawLine(point(v[0], -half * .5), point(v[0], half * .5)); p->drawLine(point(v[4], -half * .5), point(v[4], half * .5));
    QRectF r = QRectF(point(v[1], -half), point(v[3], half)).normalized();
    if ((upright ? r.height() : r.width()) < u(2)) r.adjust(upright ? 0 : -u(1), upright ? -u(1) : 0, upright ? 0 : u(1), upright ? u(1) : 0);
    QColor soft = c; soft.setAlphaF(c.alphaF() * .5); fill(p, r, texture, soft);
    p->setPen(QPen(c, u(1.3))); p->setBrush(Qt::NoBrush); p->drawRect(r);
    p->setPen(QPen(c, u(2.6), Qt::SolidLine, Qt::FlatCap)); p->drawLine(point(v[2], -half), point(v[2], half));
}

/// The days like this one along a line, and this one on it. figure: {days, box}; extra: this day's value.
void Drawing::spread(QPainter *p)
{
    const QVariantMap g = map(m_figure); const QVariantList days = list(g["days"]); const qreal now = num(m_extra);
    qreal lo = now, hi = now;
    for (const QVariant &d : days) { const qreal v = num(list(d).value(1)); lo = std::isnan(lo) ? v : qMin(lo, v); hi = std::isnan(hi) ? v : qMax(hi, v); }
    if (std::isnan(lo)) return;
    const qreal pad = u(10), span = hi > lo ? hi - lo : 1, mid = height() / 2; const bool one = !(hi > lo);
    const auto x = [&](qreal v) { return one ? width() / 2 : pad + (v - lo) / span * (width() - 2 * pad); };
    const QVariantList b = list(g["box"]);
    if (b.size() == 5) box(p, b, false, mid, u(8), x, faded(.75), 1);
    p->setPen(Qt::NoPen); p->setBrush(faded(b.size() == 5 ? .3 : .8));
    for (const QVariant &d : days) p->drawEllipse(QPointF(x(num(list(d).value(1))), mid), u(1.9), u(1.9));
    if (!std::isnan(now)) today(p, QPointF(x(now), mid));
}

/// Upright boxes side by side. figure: [{label, days, box}]; extra: {value, at, names}.
void Drawing::columns(QPainter *p)
{
    const QVariantList groups = list(m_figure); if (groups.isEmpty()) return;
    const QVariantMap e = map(m_extra); const qreal now = num(e["value"]); const int own = e.contains("at") ? e["at"].toInt() : -1;
    qreal lo = now, hi = now;
    for (const QVariant &g : groups) for (const QVariant &d : list(map(g)["days"])) { const qreal v = num(list(d).value(1)); lo = std::isnan(lo) ? v : qMin(lo, v); hi = std::isnan(hi) ? v : qMax(hi, v); }
    if (std::isnan(lo)) return;
    const QFont f = letters(12); p->setFont(f); const qreal foot = QFontMetricsF(f).height() + u(6), pad = u(10), w = width() / groups.size(), span = hi > lo ? hi - lo : 1, tall = height() - foot;
    const auto y = [&](qreal v) { return tall - pad - (v - lo) / span * (tall - 2 * pad); };
    for (int i = 0; i < groups.size(); ++i) {
        const QVariantMap g = map(groups[i]); const qreal cx = w * (i + .5); const bool here = own < 0 || own == i; const QColor c = faded(here ? .85 : .5);
        const QVariantList b = list(g["box"]); if (b.size() == 5) box(p, b, true, cx, qMin(w * .3, u(14)), y, c, own == i ? 1 : 2);
        p->setPen(Qt::NoPen); QColor dot = c; dot.setAlphaF(b.size() == 5 ? .3 : .75); p->setBrush(dot);
        for (const QVariant &d : list(g["days"])) p->drawEllipse(QPointF(cx, y(num(list(d).value(1)))), u(1.8), u(1.8));
        if (own == i && !std::isnan(now)) today(p, QPointF(cx, y(now)));
        p->setPen(faded(own == i ? 1 : .62)); p->drawText(QRectF(cx - w, tall, 2 * w, foot), Qt::AlignHCenter | Qt::AlignBottom, g["label"].toString());
    }
}

/// One device, or the settled line, across a day. figure: [[from, to]] or [{from, to, device}]; extra: {texture} or {textures: {device: n}, hours: []}.
void Drawing::lanes(QPainter *p)
{
    const QVariantMap e = map(m_extra); const QVariantMap by = map(e["textures"]); const QVariantList hours = list(e["hours"]);
    const qreal tall = hours.isEmpty() ? height() : u(14);
    p->setPen(QPen(faded(.16), u(1))); p->drawLine(QPointF(0, tall / 2), QPointF(width(), tall / 2));
    for (const QVariant &s : list(m_figure)) {
        const QVariantList two = list(s); const QVariantMap one = map(s); const bool plain = two.size() == 2;
        const qreal a = plain ? num(two[0]) : num(one["from"]), b = plain ? num(two[1]) : num(one["to"]);
        const QRectF r(a * width(), tall / 2 - u(6), qMax((b - a) * width(), u(2)), u(12));
        p->fillRect(r, m_paper); fill(p, r, plain ? e["texture"].toInt() : by.value(one["device"].toString()).toInt(), plain ? faded(.85) : m_glow);
    }
    if (hours.isEmpty()) return;
    qreal top = 0; for (const QVariant &h : hours) top = qMax(top, num(h, 0)); if (top <= 0) return;
    const qreal w = width() / 24, room = height() - tall - u(4);
    for (int h = 0; h < hours.size(); ++h) { const qreal v = num(hours[h], 0); if (v > 0) fill(p, QRectF(h * w + u(1), height() - v / top * room, w - u(2), v / top * room), 0, faded(.5)); }
}

/// One day's hours as bars. figure: [24]; extra: {top, own, level, low}.
void Drawing::hours(QPainter *p)
{
    const QVariantMap e = map(m_extra); const qreal top = num(e["top"], 1), low = num(e["low"], 0); const bool own = e["own"].toBool();
    const QVariantList h = list(m_figure); const qreal w = width() / 24, span = top > low ? top - low : 1;
    p->setPen(QPen(faded(.14), u(1))); p->drawLine(QPointF(0, height() - u(.5)), QPointF(width(), height() - u(.5)));
    for (int i = 0; i < h.size(); ++i) { const qreal v = num(h[i]); if (std::isnan(v)) continue; const qreal t = qBound(0.0, (v - low) / span, 1.0) * height(); if (v > low) fill(p, QRectF(i * w + u(.7), height() - qMax(t, u(1.5)), w - u(1.4), qMax(t, u(1.5))), 0, own ? m_glow : faded(.6)); }
}

/// Twelve weeks of days in a row, over the usual range. figure: [84]; extra: {low, high}, or {lows, highs} for a range that moved with the time.
void Drawing::strip(QPainter *p)
{
    const QVariantList d = list(m_figure); if (d.isEmpty()) return; const QVariantMap e = map(m_extra); const qreal a = num(e["low"]), b = num(e["high"]);
    const QVariantList lows = list(e["lows"]), highs = list(e["highs"]);
    qreal lo = a, hi = b; for (const QVariant &v : d + lows + highs) { const qreal n = num(v); if (std::isnan(n)) continue; lo = std::isnan(lo) ? n : qMin(lo, n); hi = std::isnan(hi) ? n : qMax(hi, n); }
    if (std::isnan(lo)) return;
    const qreal pad = u(9), span = hi > lo ? hi - lo : 1, w = (width() - 2 * pad) / qMax(1, d.size() - 1);
    const auto y = [&](qreal v) { return height() - pad - (v - lo) / span * (height() - 2 * pad); };
    if (!std::isnan(a) && !std::isnan(b)) fill(p, QRectF(0, y(b), width(), qMax(y(a) - y(b), u(2))), 1, faded(.28));
    if (lows.size() == d.size() && highs.size() == d.size()) {
        QPolygonF band; for (int i = 0; i < d.size(); ++i) if (!std::isnan(num(lows[i]))) band << QPointF(pad + i * w, y(num(highs[i])) - u(1));
        for (int i = d.size() - 1; i >= 0; --i) if (!std::isnan(num(lows[i]))) band << QPointF(pad + i * w, y(num(lows[i])) + u(1));
        if (band.size() > 3) { QPainterPath path; path.addPolygon(band); path.closeSubpath(); fill(p, path, 1, faded(.28)); }
    }
    const auto away = [&](int i, qreal v) { return v < num(lows.value(i), a) || v > num(highs.value(i), b); };
    // A stretch that moved away from the weeks before it.
    for (const QVariant &c : list(e["changes"])) { const QVariantMap m = map(c); const QRectF r(pad + (m["at"].toInt() - .5) * w, 0, (m["to"].toInt() - m["at"].toInt() + 1) * w, height()); p->fillRect(r, faded(.09)); p->fillRect(QRectF(r.left(), height() - u(2), r.width(), u(2)), m_glow); }
    p->setPen(Qt::NoPen);
    for (int i = 0; i < d.size(); ++i) { const qreal v = num(d[i]); if (std::isnan(v)) continue; const QPointF q(pad + i * w, y(v)); if (i == d.size() - 1) today(p, q); else { p->setBrush(faded(away(i, v) ? 1 : .55)); p->drawEllipse(q, u(1.9), u(1.9)); } }
}

/// Twelve weeks of a habit, a column a week, Monday on top. Cells grow with the amount; a small dot is a day it did not happen, nothing is a day nobody was looking.
void Drawing::grid(QPainter *p)
{
    const QVariantList d = list(m_figure); const int now = m_extra.toInt(); qreal top = 0; for (const QVariant &v : d) top = qMax(top, num(v, 0));
    const int weeks = qMax(1, d.size() / 7); const qreal w = width() / weeks, h = height() / 7, big = qMin(w, h) * .46;
    for (int i = 0; i < d.size(); ++i) {
        const qreal v = num(d[i]); const QPointF c((i / 7 + .5) * w, (i % 7 + .5) * h);
        if (i == now) { p->setBrush(Qt::NoBrush); p->setPen(QPen(faded(.5), u(1))); p->drawEllipse(c, big, big); }
        if (std::isnan(v)) continue;
        p->setPen(Qt::NoPen);
        if (v <= 0) { p->setBrush(faded(.28)); p->drawEllipse(c, u(1.1), u(1.1)); continue; }
        const qreal r = big * (.45 + .55 * std::sqrt(v / top)); p->setBrush(i == now ? m_glow : faded(.86));
        QPolygonF side; const int n = 6; for (int k = 0; k < n; ++k) { const qreal t = 2 * M_PI * k / n + (i % 5) * .21; side << c + QPointF(std::cos(t), std::sin(t)) * r * 1.12; }
        p->drawPath(rounded(side, .5));
    }
}

/// A year, a column a week. A cell grows from the low days to the high ones; a line under the year is a named stretch. extra: {low, high, months, marks, spot}.
void Drawing::year(QPainter *p)
{
    const QVariantList d = list(m_figure); const QVariantMap e = map(m_extra); const qreal lo = num(e["low"], 0), hi = num(e["high"], 1), span = hi > lo ? hi - lo : 1; const int spot = e.contains("spot") ? e["spot"].toInt() : -1;
    const QFont f = letters(11); p->setFont(f); const qreal foot = u(20) * m_textScale, w = width() / 53, h = (height() - foot) / 7, big = qMin(w, h) * .5;
    p->setPen(Qt::NoPen);
    for (int i = 0; i < d.size(); ++i) {
        const qreal v = num(d[i]); if (std::isnan(v)) continue; const QPointF c((i / 7 + .5) * w, (i % 7 + .5) * h); const qreal t = qBound(0.0, (v - lo) / span, 1.0);
        p->setBrush(i == spot ? m_glow : faded(.35 + .55 * t)); const qreal r = big * (.32 + .68 * t); p->drawEllipse(c, r, r);
    }
    for (const QVariant &v : list(e["marks"])) { const QVariantMap m = map(v); const int a = m["from"].toInt(), b = m["to"].toInt(); p->fillRect(QRectF(a / 7 * w, height() - foot + u(1), (b / 7 - a / 7 + 1) * w, u(2)), m_glow); }
    p->setPen(faded(.62)); const QFontMetricsF size(f); const QVariantList months = list(e["months"]);
    // Every month where there is room, or every second or third one: never some and not others.
    const int each = qMax(1, int(std::ceil((size.horizontalAdvance("Mar") + u(7)) / (w * 4.35))));
    for (int i = 0; i < months.size(); i += each) { const QVariantList m = list(months[i]); const QString t = m.value(1).toString(); const qreal x = m.value(0).toInt() * w; if (x + size.horizontalAdvance(t) <= width()) p->drawText(QPointF(x, height() - u(2)), t); }
}

void Drawing::swatch(QPainter *p) { fill(p, QRectF(0, height() / 2 - u(6), width(), u(12)), m_figure.toInt(), faded(.85)); }

/// A mark shaped like a cell. figure: 0 empty to 1 full; extra: which of a few shapes.
void Drawing::cell(QPainter *p)
{
    static const qreal reach[4][6] = {{1, .9, 1.02, .93, 1, .88}, {.92, 1.03, .9, 1, .9, 1.02}, {1.03, .92, .96, 1.02, .88, .97}, {.95, 1, 1.02, .88, 1.01, .93}};
    const int which = qAbs(m_extra.toInt()) % 4; const QPointF c(width() / 2, height() / 2); const qreal r = qMin(width(), height()) / 2 - u(1.5);
    QPolygonF side; for (int k = 0; k < 6; ++k) { const qreal t = 2 * M_PI * k / 6 + .35 + which * .4; side << c + QPointF(std::cos(t), std::sin(t)) * r * reach[which][k]; }
    const QPainterPath path = rounded(side, .55); const qreal full = qBound(0.0, num(m_figure, 0), 1.0);
    if (full >= 1) p->fillPath(path, m_glow);
    else if (full > 0) { p->save(); p->setClipPath(path); QRectF part(0, height() * (1 - full), width(), height() * full); QColor g = m_glow; p->fillRect(part, g); p->restore(); }
    p->setPen(QPen(full > 0 ? m_glow : faded(.6), u(1.4))); p->setBrush(Qt::NoBrush); p->drawPath(path);
}

/// Four small cells, as many full as steps a link has passed.
void Drawing::strength(QPainter *p)
{
    const int n = m_figure.toInt(); const qreal h = height(), w = width() / 4; p->setPen(QPen(faded(.55), u(1)));
    for (int i = 0; i < 4; ++i) { QPolygonF s; for (int k = 0; k < 6; ++k) { const qreal t = 2 * M_PI * k / 6 + .5 + i * .3; s << QPointF(w * (i + .5), h / 2) + QPointF(std::cos(t), std::sin(t)) * qMin(w, h) * .44; } p->setBrush(i < n ? m_ink : Qt::transparent); p->drawPath(rounded(s, .5)); }
}

/// The days of a test, two weeks a row: full with the change, empty without, today ringed. figure: "1001…"; extra: today's number.
void Drawing::plan(QPainter *p)
{
    const QString days = m_figure.toString(); const int now = m_extra.toInt(); const qreal w = width() / 14, r = w * .36;
    for (int i = 0; i < days.size(); ++i) {
        const QPointF c((i % 14 + .5) * w, (i / 14 + .5) * w); const bool on = days[i] == '1'; const QColor k = i == now ? m_glow : faded(i < now ? .9 : .4);
        QPolygonF s; for (int n = 0; n < 6; ++n) { const qreal t = 2 * M_PI * n / 6 + (i % 5) * .23; s << c + QPointF(std::cos(t), std::sin(t)) * r * (on ? 1.05 : .95); }
        p->setPen(QPen(k, u(1.2))); p->setBrush(on ? QBrush(k) : Qt::NoBrush); p->drawPath(rounded(s, .5));
        if (i == now) { p->setBrush(Qt::NoBrush); p->drawEllipse(c, w * .46, w * .46); }
    }
}

// The graph: a tissue. The engine grows the cells, the same on every platform; here their corners are rounded and their walls set apart.

void Drawing::grow()
{
    m_grown = true; m_cells.clear();
    const QVariantMap g = map(m_figure); const QVariantList nodes = list(g["nodes"]); const qreal tall = num(g["tall"], 1); if (nodes.isEmpty() || width() < 10 || height() < 10) return;
    const qreal sx = width(), sy = height() / tall;
    for (const QVariant &v : nodes) {
        const QVariantMap n = map(v); Cell c; c.id = n["id"].toString(); c.label = n["label"].toString(); c.links = n["links"].toInt(); c.alive = n["alive"].toBool(); c.at = QPointF(num(n["x"], .5) * sx, num(n["y"], .5) * sy);
        const QString kind = n["kind"].toString(), category = n["category"].toString();
        c.texture = kind == "event" || kind == "context" ? 3 : kind == "test" || kind == "rule" ? 5 : kind == "behaviour" || kind == "state" ? 4 : kind == "source" ? 0 : category == "sleep" || category == "heart" ? 1 : category == "device" ? 2 : category == "practice" || category == "mind" ? 4 : 0;
        const QVariantList xy = list(n["corners"]); QPolygonF q;
        for (int i = 0; i + 1 < xy.size(); i += 2) {
            QPointF at(num(xy[i]) * sx, num(xy[i + 1]) * sy); const QPointF in = c.at - at; const qreal len = std::hypot(in.x(), in.y()); if (len > 1) at += in / len * u(2.4);
            // Corners closer together than this are one corner.
            if (q.isEmpty() || std::hypot(at.x() - q.last().x(), at.y() - q.last().y()) > u(8)) q << at;
        }
        if (q.size() > 3 && std::hypot(q.first().x() - q.last().x(), q.first().y() - q.last().y()) < u(8)) q.removeLast();
        if (q.size() < 3) continue;
        c.shape = rounded(q, .55); c.room = c.shape.boundingRect(); m_cells << c;
    }
}

void Drawing::graph(QPainter *p)
{
    if (!m_grown) grow();
    if (m_cells.isEmpty()) return;
    const QVariantMap g = map(m_figure); QHash<QString, int> at; for (int i = 0; i < m_cells.size(); ++i) at[m_cells[i].id] = i;
    QSet<QString> with; const auto touches = [&](const QVariantMap &e) { return m_chosen.isEmpty() || e["a"].toString() == m_chosen || e["b"].toString() == m_chosen; };
    const QVariantList edges = list(g["edges"]);
    for (const QVariant &v : edges) { const QVariantMap e = map(v); if (touches(e)) with << e["a"].toString() << e["b"].toString(); }
    for (const Cell &c : qAsConst(m_cells)) {
        const bool own = c.id == m_chosen, near = c.alive && (m_chosen.isEmpty() ? c.links > 0 : with.contains(c.id));
        if (own) { QColor w = m_glow; w.setAlphaF(.2); p->fillPath(c.shape, w); }
        else if (c.alive) fill(p, c.shape, c.texture, faded(c.texture == 0 ? (near ? .1 : .05) : near ? .17 : .06));
        p->setBrush(Qt::NoBrush); p->setPen(QPen(own ? m_glow : faded(!c.alive ? .1 : near ? .5 : .2), u(own ? 2 : 1.2))); p->drawPath(c.shape);
    }
    const auto channel = [&](const QVariantMap &e, qreal wide, QColor c, bool arrow, bool minus) {
        const int i = at.value(e["a"].toString(), -1), j = at.value(e["b"].toString(), -1); if (i < 0 || j < 0) return;
        const QPointF a = m_cells[i].at, b = m_cells[j].at, d = b - a; const qreal len = std::hypot(d.x(), d.y()); if (len < 1) return; const QPointF side(-d.y() / len, d.x() / len);
        const QPointF bend = (a + b) / 2 + side * len * .12; QPainterPath path(a); path.quadTo(bend, b);
        QPen pen(c, wide, minus ? Qt::DashLine : Qt::SolidLine, minus ? Qt::FlatCap : Qt::RoundCap); if (minus) pen.setDashPattern({3 / qMax(.6, wide / u(3)), 2 / qMax(.6, wide / u(3))}); p->setPen(pen); p->setBrush(Qt::NoBrush); p->drawPath(path);
        if (!arrow) return; // the next day: a head part of the way along
        const QPointF m = path.pointAtPercent(.6), n = path.pointAtPercent(.66), t = (n - m) / std::hypot(n.x() - m.x(), n.y() - m.y()), s(-t.y(), t.x()); const qreal z = u(4) + wide / 2;
        QPainterPath head(m + t * z * 1.5); head.lineTo(m + s * z); head.lineTo(m - s * z); head.closeSubpath(); p->fillPath(head, c);
    };
    // With nothing chosen only the surest links are bright; the rest are there, and a press on a cell brings out its own.
    for (int pass = 0; pass < 2; ++pass) { int seen = 0; for (const QVariant &v : edges) {
        const QVariantMap e = map(v); const bool link = e["link"].toBool(), lit = touches(e); if (link != (pass == 1)) continue;
        if (!link) { channel(e, u(1.3), faded(!lit ? .06 : m_chosen.isEmpty() ? .18 : .7), false, false); continue; }
        const bool bright = lit && (!m_chosen.isEmpty() || seen++ < 9);
        channel(e, bright ? u(.9 + .6 * e["step"].toInt()) : u(1.2), bright ? m_accent : faded(lit ? .22 : .1), bright && e["lag"].toInt() > 0, !e["up"].toBool());
    } }
    for (const Cell &c : qAsConst(m_cells)) {
        const bool lit = c.alive && (m_chosen.isEmpty() || with.contains(c.id) || c.id == m_chosen);
        QFont f = letters(12.5); QRectF r(0, 0, 2 * qMin(c.at.x() - c.room.left(), c.room.right() - c.at.x()) - u(14), c.room.height() - u(8)); r.moveCenter(c.at);
        const int how = Qt::AlignCenter | Qt::TextWordWrap; QRectF need = QFontMetricsF(f).boundingRect(r, how, c.label);
        for (qreal s = 11.5; s * m_textScale >= 8.5 && (need.height() > r.height() || need.width() > r.width()); s -= 1) { f = letters(s); need = QFontMetricsF(f).boundingRect(r, how, c.label); }
        QColor back = m_paper; back.setAlphaF(.78); p->setPen(Qt::NoPen); p->setBrush(back); p->drawRoundedRect(need.adjusted(-u(4), -u(1), u(4), u(1)), u(5), u(5));
        p->setFont(f); p->setPen(c.id == m_chosen ? m_ink : faded(!c.alive ? .25 : lit ? .95 : .4)); p->drawText(r, how, c.label);
    }
}

QString Drawing::hit(qreal x, qreal y)
{
    if (!m_grown) grow();
    for (const Cell &c : qAsConst(m_cells)) if (c.shape.contains(QPointF(x, y))) return c.id;
    return {};
}
