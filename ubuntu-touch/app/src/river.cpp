// One thing as a river. What comes first runs into it from above, what follows runs out below, what goes along lies beside it. The
// engine works out the banks, the same on every phone; here they are filled. The ink thickens towards the band: the surer, the further.
#include "drawing.h"
#include <QImage>
#include <QPainter>
#include <QPainterPath>
#include <QRandomGenerator>
#include <QtMath>
#include <algorithm>
#include <cmath>
#include <vector>

namespace {
using Line = QVector<qreal>;
Line line(const QVariant &v) { Line l; const auto all = v.toList(); l.reserve(all.size()); for (const QVariant &x : all) l << x.toDouble(); return l; }
/// The water is never level: how far the edge of the band, and the ink with it, stands above its line. As in the engine.
qreal swell(qreal x) { return .024 * std::sin(x * 7.7 + .6) + .013 * std::sin(x * 15.6 + 2); }

struct Stream {
    QString run, grain, label, does; qreal strength, from, to, reach; int more; Line left, right;
    explicit Stream(const QVariantMap &m) : run(m["run"].toString()), grain(m["grain"].toString()), label(m["label"].toString()), does(m["does"].toString()), strength(m["strength"].toDouble()), from(m["from"].toDouble()), to(m["to"].toDouble()),
        reach(m["reach"].toDouble()), more(m["more"].toInt()), left(line(m["left"])), right(line(m["right"])) {}
    bool drawn() const { return left.size() > 1 && right.size() == left.size() && to > from; }
    bool beside() const { return run == "beside"; }
    qreal at(const Line &l, qreal y) const { const qreal t = qBound(0.0, (y - from) / (to - from), 1.0) * (l.size() - 1); const int i = qMin(int(t), l.size() - 2); return l[i] + (l[i + 1] - l[i]) * (t - i); }
    qreal a(qreal y) const { return at(left, y); }
    qreal b(qreal y) const { return at(right, y); }
    qreal ramp(qreal across) const { if (reach <= 0) return 0; const qreal s = across / reach; return s <= 0 ? 1 : s >= 1 ? 0 : s < .36 ? 1 - s / .36 * .48 : s < .7 ? .52 - (s - .36) / .34 * .36 : .16 * (1 - (s - .7) / .3); }
};

struct Bed {
    qreal tall, top, bottom; Line left, right; std::vector<Stream> streams; bool up = false, down = false; qreal flat = 1; // how much of its height it was given
    Bed(const QVariantMap &m, qreal wide, qreal high) : tall(m["tall"].toDouble()), top(m["top"].toDouble()), bottom(m["bottom"].toDouble()), left(line(m["left"])), right(line(m["right"])) {
        const auto all = m["streams"].toList(); for (const QVariant &v : all) { Stream s(v.toMap()); up |= s.run == "in"; down |= s.run == "out"; streams.push_back(s); }
        if (wide > 0 && high > 0 && tall > 0) flat = qBound(.5, high / wide / tall, 1.0);
        tall *= flat; top *= flat; bottom *= flat; for (Stream &s : streams) { s.from *= flat; s.to *= flat; } }
    bool drawn() const { return tall > 0 && left.size() > 1 && right.size() == left.size(); }
    qreal rise(qreal x) const { return swell(x) * flat; }
    /// How much ink there is at a point, 0 to 1.
    qreal much(const Stream &s, qreal x, qreal y) const {
        if (!s.beside()) { const qreal v = y + rise(x); return s.ramp(s.run == "in" ? (s.to - v) / (s.to - s.from) : (v - s.from) / (s.to - s.from)); }
        const qreal a = s.a(y), b = s.b(y); if (b - a < .004) return 0;
        const qreal mid = (top + bottom) / 2, off = (y - mid) / qMax(mid - s.from, s.to - mid);
        return s.ramp(qMax(0.0, (a > .5 ? x - a : b - x) / .3 + swell(y) * .8) + off * off * .5); // towards its tips a leaf holds no ink
    }
};

/// Through the middles between the points, so that a bank bends and never breaks.
void curve(QPainterPath &path, const QPolygonF &p, bool start)
{
    if (start) path.moveTo(p[0]); else path.lineTo(p[0]);
    for (int i = 1; i < p.size() - 1; ++i) path.quadTo(p[i], (p[i] + p[i + 1]) / 2);
    path.lineTo(p.last());
}

QPainterPath body(const Stream &s, qreal w)
{
    const int n = s.left.size(); const auto y = [&](int i) { return (s.from + (s.to - s.from) * i / (n - 1)) * w; };
    QPolygonF a, b; const auto add = [&](qreal l, qreal r, qreal y) { a << QPointF(l * w, y); b.prepend(QPointF(r * w, y)); };
    for (int i = 0; i < n; ++i) {
        add(s.left[i], s.right[i], y(i)); if (!s.beside() || i == n - 1) continue;
        // A leaf is round at its tips: there the square of its width grows evenly, not the width.
        const bool right = s.left[0] > .5; const qreal p = std::pow(s.right[i] - s.left[i], 2), q = std::pow(s.right[i + 1] - s.left[i + 1], 2);
        for (qreal t : {.08, .3, .6}) { const qreal wide = std::sqrt(p + (q - p) * t), in = right ? s.left[i] + (s.left[i + 1] - s.left[i]) * t : s.right[i] + (s.right[i + 1] - s.right[i]) * t; add(right ? in : in - wide, right ? in + wide : in, y(i) + (y(i + 1) - y(i)) * t); }
    }
    QPainterPath path; curve(path, a, true); curve(path, b, false); path.closeSubpath(); return path;
}

/// The band of the main thing: its open edges swell, its closed ones are round.
QPainterPath band(const Bed &r, qreal w)
{
    const int n = r.left.size(), h = 40; const auto y = [&](int i) { return (r.top + (r.bottom - r.top) * i / (n - 1)) * w; };
    const qreal l0 = r.left.first(), r0 = r.right.first(), l1 = r.left.last(), r1 = r.right.last(); QPainterPath path;
    path.moveTo(l0 * w, (r.top - (r.up ? r.rise(l0) : 0)) * w);
    if (r.up) for (int i = 1; i <= h; ++i) { const qreal x = l0 + (r0 - l0) * i / h; path.lineTo(x * w, (r.top - r.rise(x)) * w); }
    // Where the band is closed its corners are quarter circles, drawn finer than the engine's steps.
    const auto round = [&](qreal v) { const qreal c = .11 * r.flat, d = !r.up && v - r.top < c ? c - (v - r.top) : !r.down && r.bottom - v < c ? c - (r.bottom - v) : 0; return d <= 0 ? 0 : (c - std::sqrt(qMax(0.0, c * c - d * d))) / r.flat; };
    QPolygonF a, b; for (int i = 0; i < n; ++i) for (qreal t : {0.0, .08, .3, .6}) {
        if (i == n - 1 && t > 0) break;
        const int j = qMin(i + 1, n - 1); const qreal v0 = y(i) / w, v1 = y(j) / w, v = v0 + (v1 - v0) * t; const auto at = [&](qreal p, qreal q) { return p + (q - p) * t; };
        a << QPointF((at(r.right[i] + round(v0), r.right[j] + round(v1)) - round(v)) * w, v * w); b.prepend(QPointF((at(r.left[i] - round(v0), r.left[j] - round(v1)) + round(v)) * w, v * w));
    }
    curve(path, a, false);
    if (r.down) for (int i = h; i >= 0; --i) { const qreal x = l1 + (r1 - l1) * i / h; path.lineTo(x * w, (r.bottom - r.rise(x)) * w); }
    curve(path, b, false); path.closeSubpath(); return path;
}

/// The pattern of one stream, not yet cut to its banks.
void ink(QPainter *p, const Bed &r, const Stream &s, qreal w, qreal u, const QColor &c)
{
    const qreal x0 = *std::min_element(s.left.begin(), s.left.end()) * w, x1 = *std::max_element(s.right.begin(), s.right.end()) * w, y0 = s.from * w, y1 = s.to * w;
    const auto much = [&](qreal x, qreal y) { return r.much(s, x / w, y / w); };
    p->setPen(Qt::NoPen); p->setBrush(c);
    if (s.grain == "hatch" || s.grain == "lines") {
        // Every line as thick as the ink is dense.
        const bool slant = s.grain == "hatch"; const qreal gap = (slant ? 5.4 : 5.6) * u, k = M_SQRT1_2; const QPointF across = slant ? QPointF(k, k) : QPointF(0, 1);
        const auto strip = [&](qreal c, qreal from, qreal to) {
            if (to <= from) return;
            const int n = qBound(2, int((to - from) / (9 * u)), 60); QPolygonF on, off;
            const auto flush = [&] { if (on.size() > 1) { QPolygonF all = on; for (int i = off.size() - 1; i >= 0; --i) all << off[i]; p->drawPolygon(all); } on.clear(); off.clear(); };
            for (int i = 0; i <= n; ++i) { const qreal t = from + (to - from) * i / n; const QPointF at(t, slant ? c / k - t : c); const qreal d = much(at.x(), at.y()); if (d <= 0 && on.isEmpty()) continue; const qreal h = gap * d / 2 * 1.04; on << at - across * h; off << at + across * h; if (d <= 0) flush(); }
            flush();
        };
        if (slant) for (qreal c = std::floor((x0 + y0) * k / gap) * gap; c < (x1 + y1) * k; c += gap) strip(c, qMax(x0, c / k - y1), qMin(x1, c / k - y0));
        else for (qreal y = std::floor(y0 / gap) * gap; y < y1; y += gap) strip(y, x0, x1);
    } else if (s.grain == "dots") {
        const qreal g = 6.6 * u, step = g * .866;
        for (int row = int(std::floor(y0 / step)); row * step < y1; ++row) for (qreal x = std::floor(x0 / g) * g + (row % 2 ? g / 2 : 0); x < x1; x += g) { const qreal d = much(x, row * step); if (d > .004) p->drawEllipse(QPointF(x, row * step), g * .65 * std::sqrt(d), g * .65 * std::sqrt(d)); }
    } else {
        const qreal g = 2.3 * u; QRandomGenerator chance(quint32(s.label.size() * 31 + 5)); // the same grain every time
        QVector<QPointF> some[4];
        for (qreal y = y0; y < y1; y += g) for (qreal x = x0; x < x1; x += g) { const qreal d = much(x, y), n = chance.generateDouble(), i = chance.generateDouble(), j = chance.generateDouble(); if (n < d) some[qBound(0, int((d - .4) / .6 * 4), 3)] << QPointF(x + (.25 + .5 * i) * g, y + (.25 + .5 * j) * g); }
        for (int i = 0; i < 4; ++i) { p->setPen(QPen(c, (1.6 + i * .75) * u, Qt::SolidLine, Qt::RoundCap)); p->drawPoints(some[i].constData(), some[i].size()); }
    }
}

/// Words in the largest size there is room for.
struct Said { QStringList lines; QFont font; qreal line = 0; qreal height() const { return lines.size() * line; } };
QStringList wrap(const QString &text, const QFontMetricsF &m, qreal room) { QStringList out; const QStringList words = text.simplified().split(' '); for (const QString &word : words) { if (!out.isEmpty() && m.horizontalAdvance(out.last() + ' ' + word) <= room) out.last() += ' ' + word; else out << word; } return out; }
Said fit(const QString &text, qreal room, std::initializer_list<qreal> sizes, int lines, const std::function<QFont(qreal)> &font)
{
    // Two lines in a smaller size read better than three in a larger one.
    for (int most : {qMin(lines, 2), lines, lines + 2}) for (qreal z : sizes) {
        if (most < lines && z < 14) continue;
        const QFont f = font(z); const QFontMetricsF m(f); const QStringList l = wrap(text, m, room);
        if (l.size() <= most && std::all_of(l.begin(), l.end(), [&](const QString &s) { return m.horizontalAdvance(s) <= room; })) return {l, f, f.pixelSize() * 1.12};
    }
    const QFont f = font(*(sizes.end() - 1)); const QFontMetricsF m(f); QStringList l = wrap(text, m, room);
    if (l.size() > lines) { l[lines - 1] = QStringList(l.mid(lines - 1)).join(' '); l = l.mid(0, lines); }
    for (QString &s : l) s = m.elidedText(s, Qt::ElideRight, room);
    return {l, f, f.pixelSize() * 1.12};
}
qreal put(QPainter *p, const Said &s, QPointF at) { const QFontMetricsF m(s.font); p->setFont(s.font); for (int i = 0; i < s.lines.size(); ++i) p->drawText(QPointF(at.x(), at.y() + i * s.line + (s.line - m.height()) / 2 + m.ascent()), s.lines[i]); return s.height(); }
}

void Drawing::river(QPainter *p)
{
    const Bed r(m_figure.toMap(), width(), height()); if (!r.drawn() || width() < 10) return;
    const bool dark = m_paper.lightnessF() < .5, lit = m_extra.toBool(); const qreal w = width(), full = r.tall * w, soft = .05 / r.tall;
    // Each stream is cut to its banks by a mask, not a clip: a clip leaves steps along the edge.
    const qreal sharp = qMax(1.0, p->combinedTransform().m11());
    for (const Stream &s : r.streams) {
        if (!s.drawn()) continue;
        const QPainterPath bank = body(s, w); const QColor pale = faded(dark ? .062 : .055), none = faded(0);
        QLinearGradient bed(0, 0, 0, full); if (s.beside()) bed.setStops({{0, pale}, {1, pale}}); else bed.setStops({{0, none}, {soft, pale}, {1 - soft, pale}, {1, none}}); // the far ends run off the picture
        p->fillPath(bank, bed);
        const QRect room = bank.boundingRect().toAlignedRect().intersected(QRect(0, 0, qCeil(w), qCeil(full))); if (room.isEmpty() || s.more) continue;
        const auto sheet = [&] { QImage i(room.size() * sharp, QImage::Format_ARGB32_Premultiplied); i.fill(Qt::transparent); return i; };
        const auto on = [&](QImage &i, const std::function<void(QPainter *)> &draw) { QPainter q(&i); q.setRenderHint(QPainter::Antialiasing); q.scale(sharp, sharp); q.translate(-room.topLeft()); draw(&q); };
        QImage drawn = sheet(), mask = sheet();
        on(drawn, [&](QPainter *q) { ink(q, r, s, w, u(1), m_ink); }); on(mask, [&](QPainter *q) { q->fillPath(bank, Qt::black); });
        { QPainter q(&drawn); q.setCompositionMode(QPainter::CompositionMode_DestinationIn); q.drawImage(0, 0, mask); }
        p->drawImage(QRectF(room), drawn);
    }
    const QPainterPath main = band(r, w); p->fillPath(main, m_ink);
    if (lit) {
        const QColor clear(m_accent.red(), m_accent.green(), m_accent.blue(), 0); QLinearGradient light(0, (r.top - .035) * w, 0, (r.bottom + .035) * w);
        // On dark the light runs out into the white of the band; on light it keeps a clean rim.
        if (dark) { light.setStops({{0, r.up ? clear : m_accent}, {.24, m_accent}, {.78, m_accent}, {1, r.down ? clear : m_accent}}); p->fillPath(main, light); }
        else p->fillPath(main.translated(0, r.up ? u(5) : 0).intersected(main.translated(0, r.down ? -u(5) : 0)), m_accent);
    }

    // The words. They grow with the text of the phone, up to half as large again; the drawing grows with them.
    const qreal k = qMin(m_textScale, 1.5); const auto font = [&](int weight) { return [this, k, weight](qreal z) { QFont f(QStringLiteral("Hyle Grotesk Plus")); f.setWeight(weight); f.setPixelSize(qMax(1, qRound(u(z) * k))); return f; }; };
    const auto name = font(QFont::Medium), plain = font(QFont::Normal);
    p->setPen(m_ink);
    for (const Stream &s : r.streams) {
        if (!s.drawn()) continue;
        const qreal far = r.tall * .05, middle = qMin((r.top + r.bottom) / 2, s.to - .1); QVector<qreal> zone; // the narrowest its bed gets where the words stand
        if (s.run == "in") zone = {far, far + .06, far + .12, far + .18}; else if (s.run == "out") zone = {s.to - far, s.to - far - .06, s.to - far - .12, s.to - far - .18};
        else { const qreal m = s.more ? s.from + .05 : middle; zone = {m - .04, m, m + .04}; }
        const bool right = s.beside() && s.a(zone[1]) > .5; qreal a0 = 0, b0 = 1; for (qreal y : zone) { a0 = qMax(a0, s.a(y)); b0 = qMin(b0, s.b(y)); } a0 *= w; b0 *= w;
        if (s.more) { const Said m = fit("+" + QString::number(s.more), w, {17}, 1, name); put(p, m, QPointF((a0 + b0 - QFontMetricsF(m.font).horizontalAdvance(m.lines[0])) / 2, s.run == "in" ? far * w : s.run == "out" ? (s.to - far) * w - m.height() : (s.from + .012) * w)); continue; }
        const qreal a = a0 + (right ? (b0 - a0) * .36 : u(10)), room = qMax(1.0, b0 - (s.beside() && !right ? (b0 - a0) * .36 : u(5)) - a);
        const QString does = lit ? s.does : QString(), unit = does.section(' ', 1);
        const Said n = !does.isEmpty() || s.beside() ? fit(s.label, room, {15, 14, 13, 12, 11, 10}, 3, name) : s.strength > .8 ? fit(s.label, room, {21, 18, 16, 14.5, 13, 12, 11, 10}, 3, name) : fit(s.label, room, {17, 15.5, 14, 13, 12, 11, 10}, 3, name);
        Said v, m; bool under = false;
        if (!does.isEmpty()) {
            const qreal extra = unit.isEmpty() ? 0 : QFontMetricsF(plain(12)).horizontalAdvance(unit) + u(3);
            for (qreal z : {27, 23, 20, 17, 15}) { v = {{does.section(' ', 0, 0)}, plain(z), plain(z).pixelSize() * 1.12}; if (QFontMetricsF(v.font).horizontalAdvance(v.lines[0]) + extra <= room) break; }
            if (!unit.isEmpty()) m = {{unit}, plain(12), plain(12).pixelSize() * 1.12};
            under = QFontMetricsF(v.font).horizontalAdvance(v.lines[0]) + extra > room;
        }
        const qreal high = n.height() + v.height() + (under ? m.height() : 0); qreal y = s.run == "in" ? far * w : s.run == "out" ? (s.to - far) * w - high : middle * w - high / 2;
        y += put(p, n, QPointF(a, y)); if (v.lines.isEmpty()) continue;
        put(p, v, QPointF(a - 1, y)); if (m.lines.isEmpty()) continue;
        const QFontMetricsF vm(v.font), mm(m.font); // the unit stands on the number's line
        put(p, m, under ? QPointF(a, y + v.height()) : QPointF(a + vm.horizontalAdvance(v.lines[0]) + u(3), y + (v.line - vm.height()) / 2 + vm.ascent() - (m.line - mm.height()) / 2 - mm.ascent()));
    }
    const qreal a = r.left[r.left.size() / 2] * w + u(18), room = r.right[r.right.size() / 2] * w - a - u(10);
    const Said n = fit(m_figure.toMap()["label"].toString(), room, {40, 36, 32, 28, 25, 22, 19, 17, 15, 13, 12}, 2, name);
    p->setPen(lit ? QColor("#0E0F13") : m_paper); put(p, n, QPointF(a, (r.top + r.bottom) / 2 * w - n.height() / 2));
}

QString Drawing::hit(qreal x, qreal y)
{
    const Bed r(m_figure.toMap(), width(), height()); if (!r.drawn() || width() < 10) return {};
    x /= width(); y /= width();
    const bool main = y >= r.top && y <= r.bottom; const int i = main ? qBound(0, int((y - r.top) / (r.bottom - r.top) * (r.left.size() - 1)), r.left.size() - 1) : 0;
    if (main && x >= r.left[i] && x <= r.right[i]) return QStringLiteral("band");
    for (int n = 0; n < int(r.streams.size()); ++n) { const Stream &s = r.streams[n]; if (s.drawn() && y >= s.from && y <= s.to && x >= s.a(y) && x <= s.b(y)) return QString::number(n); }
    return {};
}
