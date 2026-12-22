import XCTest

/// Real gestures against the throwaway demo server only (tools/demo-ha.sh): signs out of whatever server the app had,
/// signs in to http://127.0.0.1:8124. Skipped in the default test run; run with
/// `xcodebuild test ... -only-testing:HomestillUITests`.
final class DemoUITests: XCTestCase {
    func testLongPressSheetAndSlider() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["light.ceiling_lights"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        let before = tile.label
        tile.press(forDuration: 0.8)
        let slider = app.sliders["Brightness"]
        XCTAssertTrue(slider.waitForExistence(timeout: 5))
        sleep(1)
        XCTAssertEqual(app.switches.firstMatch.value as? String, before.contains("On") ? "1" : "0", "the long press must not also toggle")
        slider.adjust(toNormalizedSliderPosition: 0.25)
        sleep(2)
        app.swipeDown(velocity: .fast) // dismiss the sheet
        let label = app.descendants(matching: .any)["light.ceiling_lights"].label
        XCTAssertTrue(label.contains("On · 2"), label) // ~25% came back from the server as the live state
    }

    /// The tab bar is a TabBar on iPhone; on iPad the tabs sit in the top bar.
    func tab(_ app: XCUIApplication, _ name: String) {
        let b = app.tabBars.buttons[name]
        (b.exists ? b : app.buttons[name].firstMatch).tap()
    }

    /// iPhone: swipe the sheet down. iPad: tap beside the page sheet (a swipe could land on the color wheel).
    func dismissSheet(_ app: XCUIApplication) {
        if app.windows.firstMatch.frame.width > 700 { app.coordinate(withNormalizedOffset: CGVector(dx: 0.01, dy: 0.5)).tap() }
        else { app.swipeDown(velocity: .fast) }
    }

    func testColorWheel() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["light.ceiling_lights"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        tile.press(forDuration: 0.8)
        let wheel = app.descendants(matching: .any)["wheel"]
        XCTAssertTrue(wheel.waitForExistence(timeout: 5))
        wheel.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1)).tap() // straight up: hue 270, saturation 80
        sleep(2)
        dismissSheet(app)
        sleep(1)
        tile.press(forDuration: 0.8)
        XCTAssertTrue(wheel.waitForExistence(timeout: 5))
        let v = wheel.value as? String ?? ""
        XCTAssertTrue(v.hasPrefix("Hue 27") || v.hasPrefix("Hue 26"), v) // came back from the server
    }

    func testPalette() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["light.ceiling_lights"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        tile.press(forDuration: 0.8)
        XCTAssertTrue(app.buttons["Edit"].waitForExistence(timeout: 5))
        app.buttons["Edit"].tap(); app.buttons["Reset"].tap(); app.buttons["Done"].tap() // sign-out keeps the palette: start from the default
        let red = app.buttons["Hue 0°, saturation 100%"]
        XCTAssertTrue(red.waitForExistence(timeout: 5))
        red.tap()
        let wheel = app.descendants(matching: .any)["wheel"]
        XCTAssertTrue(wheel.waitForExistence(timeout: 5))
        let p = NSPredicate(format: "value BEGINSWITH 'Hue 0 degrees, saturation 100'")
        wait(for: [expectation(for: p, evaluatedWith: wheel)], timeout: 5)
        app.buttons["Edit"].tap()
        red.tap() // removes it
        XCTAssertFalse(red.waitForExistence(timeout: 1))
        app.buttons["Add the current color"].tap() // the light is red now
        XCTAssertTrue(red.waitForExistence(timeout: 2))
        app.buttons["Reset"].tap()
        app.buttons["Done"].tap()
        app.buttons["Coolest white"].tap()
        XCTAssertTrue(app.buttons["Hue 0°, saturation 100%"].exists)
    }

    func testFullScreenCameraRotates() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass", "-tab", "cameras"]
        app.launch()
        let card = app.descendants(matching: .any)["camera.demo_camera"].firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 20))
        card.tap()
        XCTAssertTrue(app.buttons["Close"].waitForExistence(timeout: 5))
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(2)
        let f = app.windows.firstMatch.frame
        XCUIDevice.shared.orientation = .portrait
        XCTAssertGreaterThan(f.width, f.height)
        app.buttons["Close"].tap()
        XCTAssertTrue(card.waitForExistence(timeout: 5))
    }

    /// The demo's stub `onvif` camera: its full-screen view shows the pan/tilt pad. Each tap calls `onvif.ptz`, which the
    /// stub keeps in the camera's `last_ptz` attribute (check it over REST: this test can't read it).
    func testPanTilt() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass",
                               "-tab", "cameras"]
        app.launch()
        let card = app.descendants(matching: .any)["camera.gate_camera"].firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 20))
        card.tap()
        let up = app.buttons["Tilt up"]
        XCTAssertTrue(up.waitForExistence(timeout: 5))
        for b in ["Pan left", "Pan right", "Tilt down"] { XCTAssertTrue(app.buttons[b].isHittable, b) }
        up.tap()
        sleep(1)
        app.buttons["Close"].tap()
        XCTAssertTrue(card.waitForExistence(timeout: 5))
        app.descendants(matching: .any)["camera.demo_camera"].firstMatch.tap() // a camera that can't move has no pad
        XCTAssertTrue(app.buttons["Close"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Tilt up"].exists)
    }

    /// Edit cameras reorders the Cameras tab; Start tab in Settings decides where the next launch opens; both survive it.
    func testCameraOrderAndStartTab() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        XCTAssertTrue(app.descendants(matching: .any)["switch.decorative_lights"].firstMatch.waitForExistence(timeout: 20), "starts on Home")
        app.buttons["Settings"].tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Start tab'")).firstMatch.tap()
        app.cells.buttons["Cameras"].tap() // the menu's, not the tab
        app.buttons["Done"].tap()
        app.terminate()
        app.launchArguments = []
        app.launch()
        let demo = app.descendants(matching: .any)["camera.demo_camera"].firstMatch, gate = app.descendants(matching: .any)["camera.gate_camera"].firstMatch
        XCTAssertTrue(demo.waitForExistence(timeout: 20), "starts on Cameras")
        func demoFirst() -> Bool { (demo.frame.minY, demo.frame.minX) < (gate.frame.minY, gate.frame.minX) }
        XCTAssertTrue(demoFirst(), "by name")
        app.buttons["Edit cameras"].tap()
        let up = app.buttons.matching(identifier: "Move up")
        for i in stride(from: up.count - 1, to: 0, by: -1) { up.element(boundBy: i).tap() } // Gate, the last, to the top
        app.buttons["Done"].tap()
        XCTAssertTrue(demo.waitForExistence(timeout: 5))
        app.terminate()
        app.launch()
        XCTAssertTrue(gate.waitForExistence(timeout: 20))
        XCTAssertFalse(demo.exists && demoFirst(), "the saved order comes back")
    }

    /// Stars in Edit home fill the Favorites tab (a hidden tile too; a locked lock still asks once); Reset keeps them;
    /// search finds the hidden tile on Home.
    func testFavoritesAndSearch() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["switch.decorative_lights"].firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        tab(app, "Favorites")
        XCTAssertTrue(app.staticTexts["No favorites yet"].waitForExistence(timeout: 5))
        tab(app, "Home")

        app.buttons["Edit home"].tap()
        let editor = app.collectionViews["editor"]
        app.buttons["eye switch.decorative_lights"].tap() // hidden on Home, still a favorite
        for id in ["switch.decorative_lights", "lock.front_door"] {
            let star = app.buttons["star " + id]
            for _ in 0..<8 where !star.isHittable { editor.swipeUp() }
            star.tap()
            XCTAssertEqual(star.label, "Remove from favorites")
        }
        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForNonExistence(timeout: 5))

        tab(app, "Favorites")
        XCTAssertTrue(tile.waitForExistence(timeout: 5))
        let lock = app.descendants(matching: .any)["lock.front_door"].firstMatch
        XCTAssertTrue(lock.exists)
        XCTAssertLessThan(tile.frame.minX, lock.frame.minX, "in starring order")
        lock.tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(app.alerts.count, 1)
        app.alerts.firstMatch.buttons["Cancel"].tap()

        app.buttons["Edit favorites"].tap()
        app.buttons["star lock.front_door"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(lock.waitForNonExistence(timeout: 5))

        tab(app, "Home")
        app.buttons["Edit home"].tap()
        app.buttons["More"].tap()
        app.buttons["Reset Home layout"].tap()
        app.alerts["Reset?"].buttons["Reset"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForExistence(timeout: 5), "back on Home after Reset")
        tab(app, "Favorites")
        XCTAssertTrue(tile.waitForExistence(timeout: 5), "Reset keeps favorites")

        tab(app, "Home")
        app.buttons["Edit home"].tap()
        app.buttons["eye switch.decorative_lights"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForNonExistence(timeout: 5))
        let field = app.searchFields.firstMatch
        if !field.exists { app.swipeDown() }
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("DECORATIVE")
        XCTAssertTrue(tile.waitForExistence(timeout: 5), "search finds a hidden tile")
        XCTAssertFalse(app.descendants(matching: .any)["lock.front_door"].exists)
        field.typeText("zzz")
        XCTAssertFalse(tile.exists)
    }

    /// Edit home without dragging: the eye hides a tile, the row menu moves one, Reset brings Home back.
    func testEditHome() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["switch.decorative_lights"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        app.buttons["Edit home"].tap()
        let eye = app.buttons["eye switch.decorative_lights"]
        XCTAssertTrue(eye.waitForExistence(timeout: 5))
        eye.tap()
        XCTAssertTrue(app.buttons["eye switch.decorative_lights"].label == "Show")
        app.buttons["edit light.ceiling_lights"].tap()
        app.buttons["Move to room…"].tap()
        app.buttons["Kitchen"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForNonExistence(timeout: 5), "hidden on Home")
        app.terminate()
        app.launchArguments = [] // still signed in: the saved layout comes back
        app.launch()
        XCTAssertTrue(app.descendants(matching: .any)["sensor.outside_humidity"].waitForExistence(timeout: 20))
        XCTAssertFalse(tile.exists, "still hidden after a relaunch")
        let moved = app.descendants(matching: .any)["light.ceiling_lights"].firstMatch
        for _ in 0..<6 where !moved.exists { app.swipeUp() } // now in the Kitchen, further down
        XCTAssertTrue(moved.exists)
        app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast)

        app.buttons["Edit home"].tap()
        app.buttons["More"].tap()
        app.buttons["Reset Home layout"].tap()
        app.alerts["Reset?"].buttons["Reset"].tap()

        // drag Fan's handle from the Living Room onto the Kitchen's second row: it lands in the Kitchen
        let editor = app.collectionViews["editor"]
        let fan = editor.staticTexts["Fan"], kitchen = editor.staticTexts["Kitchen"]
        XCTAssertLessThan(fan.frame.minY, kitchen.frame.minY)
        let handle = editor.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Reorder' AND label CONTAINS 'Fan'")).firstMatch
        handle.press(forDuration: 0.6, thenDragTo: editor.staticTexts["Demo Water Heater"]) // the Kitchen's first tile
        let movedFan = editor.staticTexts["Living Room Fan"] // a moved tile shows its full name
        XCTAssertTrue(movedFan.waitForExistence(timeout: 3))
        XCTAssertGreaterThan(movedFan.frame.minY, kitchen.frame.minY, "Fan is under the Kitchen header")
        app.buttons["More"].tap()
        app.buttons["Reset Home layout"].tap()
        app.alerts["Reset?"].buttons["Reset"].tap()

        // Hide all empties Home; one eye brings one tile back; Show all brings the rest
        app.buttons["More"].tap()
        app.buttons["Hide all devices"].tap()
        app.alerts["Hide all devices?"].buttons["Hide all"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(app.staticTexts["No devices to show"].waitForExistence(timeout: 5), "everything hidden")
        app.buttons["Edit home"].tap()
        app.buttons["eye switch.decorative_lights"].tap()
        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForExistence(timeout: 5), "the one tile shown again")
        XCTAssertFalse(app.descendants(matching: .any)["sensor.outside_humidity"].exists, "the rest stay hidden")
        app.buttons["Edit home"].tap()
        app.buttons["More"].tap()
        app.buttons["Show all devices"].tap()
        app.alerts["Show all devices?"].buttons["Show all"].tap()

        app.buttons["Done"].tap()
        XCTAssertTrue(tile.waitForExistence(timeout: 5), "back after Reset")
        XCTAssertTrue(app.descendants(matching: .any)["sensor.outside_humidity"].waitForExistence(timeout: 5), "back after Show all")
    }

    func testTapAndScroll() {
        let app = XCUIApplication()
        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        let tile = app.descendants(matching: .any)["switch.decorative_lights"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        sleep(1)
        let wasOn = tile.label.contains("On")
        let (flipped, back) = wasOn ? ("Off", "On") : ("On", "Off")
        tile.tap()
        let shown = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in tile.label.contains(flipped) }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [shown], timeout: 5), .completed, tile.label)
        sleep(6) // past the 5 s optimistic window: the label is now the server's state
        XCTAssertTrue(tile.label.contains(flipped), tile.label)
        tile.tap() // and back
        sleep(2)
        XCTAssertTrue(tile.label.contains(back), tile.label)
        tile.swipeUp(velocity: .fast) // starting on a tile: its tap/long-press gestures must not block scrolling
        XCTAssertFalse(tile.exists && tile.isHittable, "a swipe starting on a tile scrolls")
        let lock = app.descendants(matching: .any)["lock.front_door"].firstMatch
        for _ in 0..<8 where !(lock.exists && lock.isHittable) { app.swipeUp(velocity: .fast) }
        XCTAssertTrue(lock.isHittable, "Home scrolls to Other")
    }

    /// SPEC "Feedback": the link under Sign in, the top bar button and the Settings row. The simulator has no Mail, so each
    /// tap ends in the copy toast. `TEST_RUNNER_SHOTS=<dir>` saves a screenshot of each.
    func testFeedback() {
        let app = XCUIApplication()
        let toast = app.staticTexts["No mail app opened, so the address and details are copied: paste them into an email."]
        func shot(_ name: String) {
            guard let dir = ProcessInfo.processInfo.environment["SHOTS"] else { return }
            try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
        }
        app.launchArguments = ["-signout", "1"]
        app.launch()
        app.buttons["Send feedback"].tap()
        XCTAssertTrue(toast.waitForExistence(timeout: 5))
        shot("signin")
        app.terminate()

        app.launchArguments = ["-signout", "1", "-server", "http://127.0.0.1:8124", "-user", "demo", "-pass", "demo-pass"]
        app.launch()
        XCTAssertTrue(app.descendants(matching: .any)["light.ceiling_lights"].waitForExistence(timeout: 20))
        shot("home")
        app.navigationBars.buttons["Send feedback"].tap()
        XCTAssertTrue(toast.waitForExistence(timeout: 5))
        shot("home-toast")
        sleep(6)
        app.navigationBars.buttons["Settings"].tap()
        app.buttons["Send feedback…"].tap()
        XCTAssertTrue(toast.waitForExistence(timeout: 5))
        shot("settings")
    }
}
