import XCTest

/// Walks every screen and keeps a picture of each, so a person can look at them.
final class JourneyTests: XCTestCase {
    private var app: XCUIApplication!
    private var n = 0

    override func setUp() { continueAfterFailure = true; app = XCUIApplication() }

    private func shot(_ name: String) {
        n += 1
        // A picture of a wait says nothing: the screen gets its time first.
        for _ in 0..<60 where app.activityIndicators.firstMatch.exists { Thread.sleep(forTimeInterval: 0.5) }
        Thread.sleep(forTimeInterval: 0.7)
        let a = XCTAttachment(screenshot: app.screenshot()); a.name = String(format: "%02d-%@", n, name); a.lifetime = .keepAlways; add(a)
    }
    private func back() { app.navigationBars.buttons.element(boundBy: 0).tap() }
    /// An iPad has the rooms at the top, and not in a tab bar.
    private func room(_ t: String) {
        let bar = app.tabBars.buttons[t], top = app.buttons.matching(NSPredicate(format: "label == %@", t)).firstMatch
        // The rooms come once the record is open, and a slow simulator takes its time for that.
        for _ in 0..<180 where !bar.exists && !top.exists { Thread.sleep(forTimeInterval: 0.5) }
        (bar.exists ? bar : top).tap()
    }
    /// Presses something, scrolling down to it when it is further on.
    private func tap(_ e: XCUIElement, _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        _ = e.waitForExistence(timeout: 20)
        for _ in 0..<5 where !(e.exists && e.isHittable) { app.swipeUp() }
        if e.exists { e.tap() } else { XCTFail("no \(what)", file: file, line: line) }
    }
    private var headline: XCUIElement { app.descendants(matching: .any)["headline"] }

    func testSample() throws {
        app.launchEnvironment["EBBFLOW_JOURNEY"] = "empty"; app.launch(); shot("welcome")
        tap(app.buttons["See a sample"], "sample")
        XCTAssert(headline.waitForExistence(timeout: 90))
        shot("today"); app.swipeUp(); shot("today-lower"); app.swipeDown()
        tap(app.descendants(matching: .any)["row.steps"].firstMatch, "steps"); shot("measure"); app.swipeUp(); shot("measure-lower"); back()
        room("Time"); shot("day"); app.swipeUp(); shot("day-lower"); app.swipeDown()
        tap(app.buttons["Weeks"], "weeks"); shot("weeks"); app.swipeUp(); shot("weeks-lower"); app.swipeDown(); app.swipeDown()
        tap(app.buttons["Year"], "year"); shot("year")
        room("Habits"); shot("habits"); app.buttons["Week before"].tap(); shot("habits-before"); app.buttons["Week after"].tap(); tap(app.descendants(matching: .any)["habit.water.ml"].firstMatch, "water"); shot("habit"); app.buttons["Cancel"].firstMatch.tap()
        app.swipeUp(); shot("habits-lower"); app.swipeUp(); shot("tests"); tap(app.buttons["New test"], "new test"); shot("new-test"); app.buttons["Cancel"].firstMatch.tap()
        room("Graph"); shot("graph")
        // The band says what each does, a stream leads on, and a swipe goes to the next.
        let band = app.descendants(matching: .any)["band"].firstMatch; tap(band, "band"); shot("graph-lit"); app.swipeUp(); shot("graph-joined"); app.swipeDown()
        let was = band.label; tap(app.descendants(matching: .any)["stream"].firstMatch, "stream"); expectation(for: NSPredicate(format: "label != %@", was), evaluatedWith: band); waitForExpectations(timeout: 20); shot("graph-next")
        let then = band.label; band.swipeLeft(); Thread.sleep(forTimeInterval: 4); if band.label == then { band.swipeRight() }; expectation(for: NSPredicate(format: "label != %@", then), evaluatedWith: band); waitForExpectations(timeout: 20); shot("graph-swiped")
        tap(app.descendants(matching: .any)["link"].firstMatch, "link"); shot("link"); app.swipeUp(); shot("link-lower"); back(); app.swipeUp(); shot("links"); app.swipeDown()
        tap(app.buttons["Sources"], "sources"); shot("sources")
        room("Today"); app.navigationBars.buttons["Settings"].tap(); shot("settings")
        for s in ["Sources", "Focus", "Devices", "Signals", "Sensitive", "Your normal", "Backup", "Export and restore", "Privacy"] {
            tap(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", s)).firstMatch, s); shot(s.lowercased().replacingOccurrences(of: " ", with: "-"))
            if s == "Devices" { tap(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Steps'")).firstMatch, "steps rule"); shot("rule"); back() }
            back()
        }
        tap(app.buttons["Delete everything"], "delete"); shot("delete")
    }

    /// A tap logs, and can be taken back.
    func testLogAndUndo() {
        app.launchEnvironment["EBBFLOW_JOURNEY"] = "sample"; app.launch(); room("Habits")
        let today = (Calendar.current.component(.weekday, from: .now) + 5) % 7
        let water = app.descendants(matching: .any)["habit.water.ml"].firstMatch; XCTAssert(water.waitForExistence(timeout: 90)); let before = water.label
        tap(app.buttons["log.water.ml.\(today)"], "today's cell")
        let undo = app.buttons["Undo"]; XCTAssert(undo.waitForExistence(timeout: 10)); undo.tap(); expectation(for: NSPredicate(format: "label == %@", before), evaluatedWith: water); waitForExpectations(timeout: 10)
        app.buttons["log.water.ml.\(today)"].tap(); XCTAssert(undo.waitForExistence(timeout: 10)); shot("logged"); XCTAssertNotEqual(water.label, before)
    }

    /// Readings of a watch, a ring and a phone, read from the simulator's own Health.
    func testHealth() {
        app.launchEnvironment["EBBFLOW_JOURNEY"] = "health"; app.launch()
        // A slow simulator takes its time before it asks.
        for wait in [180.0, 40, 40] {
            let all = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Turn On All' OR label == 'Turn All Categories On'")).firstMatch
            guard all.waitForExistence(timeout: wait) else { break }
            shot("health-sheet"); all.tap(); app.buttons["Allow"].firstMatch.tap()
        }
        // An iPad says that iCloud is off.
        let later = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Not Now'")).firstMatch; if later.waitForExistence(timeout: 8) { later.tap() }
        XCTAssert(headline.waitForExistence(timeout: 120)); shot("health-today")
        room("Time"); shot("health-day"); app.buttons["Day before"].tap(); shot("health-yesterday"); app.swipeUp(); shot("health-yesterday-lower")
        XCTAssert(app.staticTexts["Garmin Forerunner 265"].exists, "the watch has its own line")
        app.swipeDown(); room("Today"); app.navigationBars.buttons["Settings"].tap(); tap(app.buttons["Devices"], "devices"); shot("health-devices")
        // Stopping hides everything, and reading it again brings everything back.
        back(); tap(app.buttons["Sources"], "sources"); shot("health-sources"); tap(app.buttons["Stop Health"], "stop"); shot("health-stop"); tap(app.buttons["Stop"].firstMatch, "stop it")
        tap(app.buttons["Read Health again"], "read again"); back(); back()
        XCTAssert(app.descendants(matching: .any)["row.steps"].firstMatch.waitForExistence(timeout: 120), "the steps are back"); shot("health-again")
    }

    /// The same rooms at the largest text and in the other light.
    func testLargeTextAndLight() {
        app.launchEnvironment["EBBFLOW_JOURNEY"] = "sample"
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]
        app.launch()
        XCTAssert(headline.waitForExistence(timeout: 90)); shot("large-today"); room("Time"); shot("large-day"); room("Habits"); shot("large-habits"); room("Graph"); shot("large-graph")
        app.terminate(); app.launchArguments = []; app.launchEnvironment["EBBFLOW_DARK"] = "1"; app.launch()
        XCTAssert(headline.waitForExistence(timeout: 90)); shot("dark-today"); room("Time"); shot("dark-day"); room("Habits"); shot("dark-habits"); room("Graph"); shot("dark-graph"); tap(app.descendants(matching: .any)["band"].firstMatch, "band"); shot("dark-graph-lit"); tap(app.buttons["Sources"], "sources"); shot("dark-sources")
    }
}
