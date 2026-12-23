import XCTest

/// Walks every screen and keeps a picture of each, so a person can look at them.
final class JourneyTests: XCTestCase {
    private var app: XCUIApplication!
    private var n = 0

    override func setUp() { continueAfterFailure = true; app = XCUIApplication() }

    private func shot(_ name: String) {
        n += 1
        Thread.sleep(forTimeInterval: 0.6)
        let a = XCTAttachment(screenshot: app.screenshot()); a.name = String(format: "%02d-%@", n, name); a.lifetime = .keepAlways; add(a)
    }

    private func back() { app.navigationBars.buttons.element(boundBy: 0).tap() }
    private func tab(_ t: String) { app.tabBars.buttons[t].tap() }

    func testSample() throws {
        app.launch()
        shot("welcome")
        app.buttons["Look around first"].tap()
        XCTAssert(app.staticTexts["headline"].waitForExistence(timeout: 60) || app.otherElements["headline"].exists)
        shot("today"); app.swipeUp(); shot("today-lower"); app.swipeDown()
        app.navigationBars.buttons["Log"].tap(); shot("log"); app.buttons["Done"].tap()
        app.buttons["row.steps"].firstMatch.tap(); shot("signal"); app.swipeUp(); shot("signal-middle"); app.swipeUp(); shot("signal-lower"); back()
        tab("Time"); shot("time"); app.swipeUp(); shot("time-lower"); app.swipeDown()
        app.buttons["Day before"].tap(); shot("time-yesterday")
        tab("Habits"); shot("habits"); app.swipeUp(); shot("habits-lower")
        tab("Graph"); shot("graph"); app.swipeUp(); shot("graph-links")
        let link = app.buttons.matching(NSPredicate(format: "label CONTAINS ' and '")).firstMatch
        if link.waitForExistence(timeout: 5) { link.tap(); shot("link"); app.swipeUp(); shot("link-lower"); if app.buttons["Test it"].exists { app.buttons["Test it"].tap(); shot("new-test"); back() }; back() }
        app.navigationBars.buttons["Tests"].tap(); shot("tests"); back()
        tab("Today"); app.navigationBars.buttons["Settings"].tap(); shot("settings")
        for s in ["Devices", "Signals", "Your normal", "Focus", "Backup", "Export and restore", "Privacy"] {
            let b = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", s)).firstMatch
            if !b.isHittable { app.swipeUp() }
            guard b.exists else { XCTFail("no \(s)"); continue }
            b.tap(); shot("settings-" + s.lowercased().replacingOccurrences(of: " ", with: "-")); back()
        }
    }
}
