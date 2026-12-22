import Foundation
import Network
import Observation
import os
import Security

let clientId = "https://git.borodutch.com/backmeupplz/homestill"
let logger = Logger(subsystem: "com.borodutch.homestill", category: "ha")
@MainActor let ha = Ha()

/// A JSON value: entity attributes, kept whole (in memory and in the snapshot cache).
enum JSON: Codable, Equatable {
    case null, bool(Bool), num(Double), str(String), arr([JSON]), obj([String: JSON])

    /// From `JSONSerialization` output (NSNumber booleans stay booleans).
    init(_ v: Any?) {
        switch v {
        case let s as String: self = .str(s)
        case let n as NSNumber: self = CFGetTypeID(n) == CFBooleanGetTypeID() ? .bool(n.boolValue) : .num(n.doubleValue)
        case let a as [Any]: self = .arr(a.map(JSON.init))
        case let o as [String: Any]: self = .obj(o.mapValues(JSON.init))
        default: self = .null
        }
    }

    init(from d: Decoder) throws {
        let c = try d.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let b = try? c.decode(Bool.self) { self = .bool(b) }
        else if let n = try? c.decode(Double.self) { self = .num(n) }
        else if let s = try? c.decode(String.self) { self = .str(s) }
        else if let a = try? c.decode([JSON].self) { self = .arr(a) }
        else { self = .obj(try c.decode([String: JSON].self)) }
    }

    func encode(to e: Encoder) throws {
        var c = e.singleValueContainer()
        switch self {
        case .null: try c.encodeNil()
        case .bool(let b): try c.encode(b)
        case .num(let n): try c.encode(n)
        case .str(let s): try c.encode(s)
        case .arr(let a): try c.encode(a)
        case .obj(let o): try c.encode(o)
        }
    }

    var num: Double? { if case .num(let n) = self { n } else { nil } }
    var str: String? { if case .str(let s) = self { s } else { nil } }
    var bool: Bool? { if case .bool(let b) = self { b } else { nil } }
    var arr: [JSON]? { if case .arr(let a) = self { a } else { nil } }
}

/// One entity as `subscribe_entities` describes it: state + attributes.
struct Entity { var s: String; var a: [String: JSON] }

/// What a tile (or camera card) shows: state + every attribute. Codable for the snapshot cache.
struct Tile: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    var s: String
    var a: [String: JSON] = [:]
    /// Sensor display precision (registry `dp`).
    var dp: Int?
    /// Cameras: the `onvif` entity that pans/tilts this camera.
    var ptz: String?
    /// `friendly_name` as sent (`name` drops the area prefix); shown when the tile is moved to another room.
    /// Required in the cache: a file from before it existed doesn't decode (SPEC "Snapshot cache").
    var full = ""

    var domain: String { String(id.prefix { $0 != "." }) }
    /// Buttons, scenes and scripts carry a timestamp or `unknown` as state by design.
    var stateless: Bool { ["button", "input_button", "scene", "script"].contains(domain) }
    var unavailable: Bool { !stateless && (s == "unavailable" || s == "unknown") }
    var reading: Bool { Ha.readingDomains.contains(domain) }

    func num(_ k: String) -> Double? { a[k]?.num }
    func int(_ k: String) -> Int? { num(k).map { Int($0.rounded()) } }
    func str(_ k: String) -> String? { a[k]?.str }
    func strs(_ k: String) -> [String] { a[k]?.arr?.compactMap(\.str) ?? [] }
    func has(_ bit: Int) -> Bool { features & bit != 0 }
    var features: Int { int("supported_features") ?? 0 }
    var brightness: Int? { int("brightness") }
    var rgb: [Int]? { a["rgb_color"]?.arr?.compactMap { $0.num.map { Int($0) } } }
    var modes: [String]? { a["supported_color_modes"]?.arr?.compactMap(\.str) }
    var position: Int? { int("current_position") }
    var percentage: Int? { int("percentage") }
    var minK: Int? { int("min_color_temp_kelvin") }
    var maxK: Int? { int("max_color_temp_kelvin") }
    var kelvin: Int? { int("color_temp_kelvin") }
    var hs: [Double]? { a["hs_color"]?.arr?.compactMap(\.num) }
    var picture: String? { str("entity_picture") }
}

/// A Home section as Home Assistant arranges it. `key`: `area:<area_id>`, `scenes` or `other`.
struct Section: Codable, Identifiable, Equatable { var key: String; var name: String; var tiles: [Tile]; var id: String { key } }

/// The user's Home changes (SPEC "Customizing Home"), stored as JSON; every field is optional in the JSON.
struct Layout: Codable, Equatable {
    var order: [String] = []
    var hiddenRooms: [String] = []
    var tiles: [String: [String]] = [:]
    var moved: [String: String] = [:]
    var hidden: [String] = []
    /// The Favorites tab, in order (SPEC "Favorites").
    var favorites: [String] = []
    /// The Cameras tab's order (SPEC "Cameras screen").
    var cameras: [String] = []

    /// Moves tile `id` to position `i` of room `r` (its own room or another). The room it left needs no change.
    mutating func moveTile(_ id: String, to r: String, at i: Int, _ sections: [Section]) {
        guard sections.contains(where: { $0.key == r }) else { return }
        var ids = (Ha.arrange(sections, self).first { $0.key == r }?.tiles.map(\.id) ?? []).filter { $0 != id }
        ids.insert(id, at: min(max(i, 0), ids.count))
        let current = Set(sections.flatMap { $0.tiles.map(\.id) })
        moved[id] = sections.first { $0.tiles.contains { $0.id == id } }?.key == r ? nil : r
        tiles[r] = ids + (tiles[r] ?? []).filter { !current.contains($0) && !ids.contains($0) }
    }

    mutating func moveRoom(_ key: String, to i: Int, _ sections: [Section]) {
        var keys = Ha.arrange(sections, self).map(\.key).filter { $0 != key }
        keys.insert(key, at: min(max(i, 0), keys.count))
        let current = Set(sections.map(\.key))
        order = keys + order.filter { !current.contains($0) }
    }

    /// Moves favorite `id` to position `i`: the current favorites in the new order, then the stored ids that aren't current.
    mutating func moveFavorite(_ id: String, to i: Int, _ sections: [Section]) {
        var ids = Ha.favorites(sections, self).map(\.id).filter { $0 != id }
        ids.insert(id, at: min(max(i, 0), ids.count))
        let current = Set(sections.flatMap { $0.tiles.map(\.id) })
        favorites = ids + favorites.filter { !current.contains($0) }
    }

    /// Moves camera `id` to position `i`: every current camera in the new order, then the stored ids that aren't current.
    mutating func moveCamera(_ id: String, to i: Int, _ cams: [Tile]) {
        var ids = Ha.ordered(cams, self).map(\.id).filter { $0 != id }
        ids.insert(id, at: min(max(i, 0), ids.count))
        cameras = ids + cameras.filter { c in !cams.contains { $0.id == c } }
    }

    /// "Reset Home layout": the default Home; the favorites and the camera order stay.
    var reset: Layout { Layout(favorites: favorites, cameras: cameras) }

    /// "Hide all devices": the stored `hidden`, then every current tile id not in it, in default order. Rooms are untouched.
    mutating func hideAll(_ sections: [Section]) {
        var seen = Set<String>()
        hidden = (hidden + sections.flatMap { $0.tiles.map(\.id) }).filter { seen.insert($0).inserted }
    }

    /// "Show all devices": no hidden tiles or rooms; order, moves, favorites and cameras stay.
    mutating func showAll() { hidden = []; hiddenRooms = [] }

    /// "Export layout": the JSON with all seven fields (the encoder always writes them), so either app imports it.
    var exported: Data { (try? JSONEncoder().encode(self)) ?? Data("{}".utf8) }

    /// "Import layout": nil unless a JSON object whose known fields have their types (unknown keys are ignored).
    static func imported(_ d: Data) -> Layout? { try? JSONDecoder().decode(Layout.self, from: d) }

    /// Eye and star toggles: `\.hidden` (tiles), `\.hiddenRooms` or `\.favorites` (adds to the end).
    mutating func toggle(_ list: WritableKeyPath<Layout, [String]>, _ id: String) {
        if self[keyPath: list].contains(id) { self[keyPath: list].removeAll { $0 == id } } else { self[keyPath: list].append(id) }
    }

    /// The stored JSON; missing or broken = the default Home.
    static func parse(_ s: String?) -> Layout { s.flatMap { try? JSONDecoder().decode(Layout.self, from: Data($0.utf8)) } ?? Layout() }
}

extension Layout {
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        order = try c.decodeIfPresent([String].self, forKey: .order) ?? []
        hiddenRooms = try c.decodeIfPresent([String].self, forKey: .hiddenRooms) ?? []
        tiles = try c.decodeIfPresent([String: [String]].self, forKey: .tiles) ?? [:]
        moved = try c.decodeIfPresent([String: String].self, forKey: .moved) ?? [:]
        hidden = try c.decodeIfPresent([String].self, forKey: .hidden) ?? []
        favorites = try c.decodeIfPresent([String].self, forKey: .favorites) ?? []
        cameras = try c.decodeIfPresent([String].self, forKey: .cameras) ?? []
    }
}

/// A room as drawn: a section with the layout applied. `hidden` rooms and tiles are still listed (the editor shows them).
struct Room: Identifiable, Equatable { var key: String; var name: String; var hidden: Bool; var tiles: [Placed]; var id: String { key } }
struct Placed: Identifiable, Equatable { var t: Tile; var hidden = false; var moved = false; var id: String { t.id } }

/// The registry facts we use about an entity.
struct Reg: Equatable {
    var device: String?
    var area: String?
    var hidden = false
    var category = false
    var pl: String?
    var dp: Int?
    var skip: Bool { hidden || category }
}

enum HaError: LocalizedError {
    case signedOut, authInvalid, offline, server(String)
    var errorDescription: String? {
        switch self {
        case .signedOut: "Your session ended. Sign in again."
        case .authInvalid: "Authentication failed."
        case .offline: "Not connected to Home Assistant."
        case .server(let m): m
        }
    }
}

enum Conn { case connecting, connected, failed }
/// What a tile tap does (SPEC "Tap behavior" and "More devices").
enum TapAction: Equatable { case call(String, optimistic: String? = nil), confirmUnlock, sheet, menu, none }

// MARK: - Pure logic (unit-tested)

/// What a palette entry sends to `light.turn_on`.
enum Swatch: Equatable { case kelvin(Int), hs(Int, Int) }

/// The light sheet's palette (SPEC "Palette"): "cold"/"warm" = the light's coolest/warmest white, "<k>K" = a white, "<h>,<s>" = a color.
extension Ha {
    static let colorModes: Set = ["hs", "rgb", "rgbw", "rgbww", "xy"]
    static let defaultPalette = ["cold", "warm", "0,100", "30,100", "60,100", "120,100", "240,100", "300,100"]

    /// The stored palette; missing or broken = the default, repeats dropped.
    static func parsePalette(_ s: String?) -> [String] {
        guard let p = s.flatMap({ try? JSONDecoder().decode([String].self, from: Data($0.utf8)) }) else { return defaultPalette }
        var seen = Set<String>()
        return p.filter { seen.insert($0).inserted }
    }

    /// Entry `p` on light `t`; nil = the light can't show it (not drawn).
    static func swatch(_ p: String, _ t: Tile) -> Swatch? {
        let modes = Set(t.modes ?? [])
        let color = !modes.isDisjoint(with: colorModes)
        guard color || modes.contains("color_temp") else { return nil }
        let hs = p.split(separator: ",").compactMap { Int($0) }
        if hs.count == 2 { return color ? .hs(hs[0], hs[1]) : nil }
        let lo = t.minK ?? 2000, hi = max(t.maxK ?? max(6500, lo), lo)
        switch p {
        case "cold": return .kelvin(hi)
        case "warm": return .kelvin(lo)
        default: return Int(p.hasSuffix("K") ? String(p.dropLast()) : p).map { .kelvin(min(max($0, lo), hi)) } // HA turns it into a color without color_temp
        }
    }

    /// The light's current color as a palette entry ("+" in the editor); nil when it has none (off, or no color mode).
    static func paletteEntry(_ t: Tile) -> String? {
        switch t.str("color_mode") {
        case "color_temp": return t.kelvin.map { "\($0)K" }
        case let m? where colorModes.contains(m):
            guard let hs = t.hs, hs.count == 2 else { return nil }
            return "\(Int(hs[0].rounded())),\(Int(hs[1].rounded()))"
        default: return nil
        }
    }
}

extension Ha {
    static let controlDomains: Set = ["light", "switch", "input_boolean", "fan", "cover", "lock", "button", "input_button", "scene",
                                      "script", "siren", "remote", "valve", "climate", "water_heater", "humidifier", "media_player",
                                      "vacuum", "lawn_mower", "alarm_control_panel"]
    /// Settings and readings: shown only with an area and a known state.
    nonisolated static let readingDomains: Set = ["number", "input_number", "select", "input_select", "sensor", "binary_sensor", "weather"]
    static func shown(_ id: String) -> Bool {
        let d = String(id.prefix { $0 != "." })
        return d == "camera" || controlDomains.contains(d) || readingDomains.contains(d)
    }

    /// Applies one `subscribe_entities` event (`a` added/full, `c` diffs, `r` removed). Returns the ids whose state `s` the
    /// server set (they settle optimistic flips). Entities outside the shown domains are never stored.
    @discardableResult
    static func apply(_ ev: [String: Any], to st: inout [String: Entity]) -> Set<String> {
        var settled = Set<String>()
        if let add = ev["a"] as? [String: [String: Any]] {
            for (id, e) in add where shown(id) {
                st[id] = Entity(s: e["s"] as? String ?? "unknown", a: (e["a"] as? [String: Any] ?? [:]).mapValues(JSON.init))
                settled.insert(id)
            }
        }
        if let ch = ev["c"] as? [String: [String: Any]] {
            for (id, d) in ch {
                guard var e = st[id] else { continue }
                if let p = d["+"] as? [String: Any] {
                    if let s = p["s"] as? String { e.s = s; settled.insert(id) }
                    if let a = p["a"] as? [String: Any] { e.a.merge(a.mapValues(JSON.init)) { $1 } }
                }
                if let m = d["-"] as? [String: Any], let keys = m["a"] as? [String] { for k in keys { e.a[k] = nil } }
                st[id] = e
            }
        }
        for id in ev["r"] as? [String] ?? [] { st[id] = nil }
        return settled
    }

    /// "Living Room Lights" in "Living Room" → "Lights".
    static func displayName(_ name: String, area: String?) -> String {
        guard let area, let r = name.range(of: area + " ", options: [.caseInsensitive, .anchored]) else { return name }
        let rest = name[r.upperBound...].trimmingCharacters(in: .whitespaces)
        return rest.isEmpty ? name : rest
    }

    static func tile(_ id: String, _ e: Entity, area: String?) -> Tile {
        let full = e.a["friendly_name"]?.str ?? id
        return Tile(id: id, name: displayName(full, area: area), s: e.s, a: e.a, full: full)
    }

    /// The layout on top of Home Assistant's sections (SPEC "Customizing Home"): every room and tile, hidden ones flagged.
    nonisolated static func arrange(_ sections: [Section], _ l: Layout) -> [Room] {
        let keys = Set(sections.map(\.key)), hidden = Set(l.hidden), hiddenRooms = Set(l.hiddenRooms)
        var land: [String: [Placed]] = [:] // per room, in default order
        for s in sections {
            for var t in s.tiles {
                let to = l.moved[t.id].flatMap { keys.contains($0) ? $0 : nil } ?? s.key
                if to != s.key { t.name = t.full }
                land[to, default: []].append(Placed(t: t, hidden: hidden.contains(t.id), moved: to != s.key))
            }
        }
        var seen = Set<String>()
        let order = (l.order.filter(keys.contains) + sections.map(\.key)).filter { seen.insert($0).inserted }
        let names = Dictionary(sections.map { ($0.key, $0.name) }) { a, _ in a }
        return order.map { k in
            var rank: [String: Int] = [:]
            for (i, id) in (l.tiles[k] ?? []).enumerated() where rank[id] == nil { rank[id] = i }
            let tiles = (land[k] ?? []).enumerated()
                .sorted { (rank[$0.element.id] ?? .max, $0.offset) < (rank[$1.element.id] ?? .max, $1.offset) }.map(\.element)
            return Room(key: k, name: names[k] ?? k, hidden: hiddenRooms.contains(k), tiles: tiles)
        }
    }

    /// SPEC "Search": every tile (hidden ones too) whose name, full name or room title holds the query; blank = what Home draws.
    static func search(_ rooms: [Room], _ query: String) -> [Room] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if q.isEmpty { return visible(rooms) }
        func has(_ s: String) -> Bool { s.range(of: q, options: .caseInsensitive) != nil }
        return rooms.map { r in
            var r = r
            let room = has(r.name)
            r.tiles.removeAll { !room && !has($0.t.name) && !has($0.t.full) }
            return r
        }.filter { !$0.tiles.isEmpty }
    }

    /// SPEC "Favorites": the current tiles starred in `favorites`, in that order, each by its full name.
    nonisolated static func favorites(_ sections: [Section], _ l: Layout) -> [Tile] {
        let all = Dictionary(sections.flatMap(\.tiles).map { ($0.id, $0) }) { a, _ in a }
        var seen = Set<String>()
        return l.favorites.filter { seen.insert($0).inserted }.compactMap { id in all[id].map { var t = $0; t.name = t.full; return t } }
    }

    /// SPEC "Cameras screen": the cameras (by name) in the user's order: the ids in `cameras` first, then the rest.
    nonisolated static func ordered(_ cams: [Tile], _ l: Layout) -> [Tile] {
        var seen = Set<String>()
        let first = l.cameras.filter { seen.insert($0).inserted }.compactMap { id in cams.first { $0.id == id } }
        return first + cams.filter { !seen.contains($0.id) }
    }

    /// SPEC "Home screen" / "Cameras screen": as many columns at least `min` points wide as fit in `width` with 12 pt gaps,
    /// never fewer than `floor`. Width only (no idiom, size class or orientation): iPad windows and iPhone Duo vary freely.
    nonisolated static func columns(_ width: CGFloat, min: CGFloat, floor: Int) -> Int { Swift.max(floor, Int((width + 12) / (min + 12))) }

    /// What Home draws: rooms that aren't hidden, with their tiles that aren't; a room left empty isn't drawn.
    static func visible(_ rooms: [Room]) -> [Room] {
        rooms.filter { !$0.hidden }.map { var r = $0; r.tiles.removeAll(where: \.hidden); return r }.filter { !$0.tiles.isEmpty }
    }

    /// Home sections (Scenes, areas in registry order, Other) and the camera list.
    static func build(states: [String: Entity], reg: [String: Reg], deviceArea: [String: String],
                      areas: [(id: String, name: String)]) -> (home: [Section], cameras: [Tile]) {
        let areaName = Dictionary(areas.map { ($0.id, $0.name) }) { a, _ in a }
        var inArea: [String: [Tile]] = [:], scenes: [Tile] = [], other: [Tile] = []
        var cameras: [(t: Tile, area: String?)] = [], hiddenOnvif: [String: String] = [:]
        for (id, e) in states where shown(id) {
            let r = reg[id]
            let area = (r?.area ?? r?.device.flatMap { deviceArea[$0] }).flatMap { areaName[$0] != nil ? $0 : nil }
            let domain = String(id.prefix { $0 != "." })
            if domain == "camera", r?.hidden == true, r?.pl == "onvif", let area {
                hiddenOnvif[area] = min(hiddenOnvif[area] ?? id, id) // several in one area: the first by id
            }
            if r?.skip == true { continue }
            var t = tile(id, e, area: area.flatMap { areaName[$0] })
            t.dp = r?.dp
            if domain == "camera" {
                var c = tile(id, e, area: nil)
                c.ptz = r?.pl == "onvif" ? id : nil
                cameras.append((c, area)); continue
            }
            if t.reading, area == nil || ["unavailable", "unknown"].contains(e.s) || (domain == "sensor" && t.str("device_class") == "timestamp") {
                continue
            }
            switch domain {
            case _ where area != nil: inArea[area!, default: []].append(t)
            case "scene", "script": scenes.append(t)
            default: other.append(t)
            }
        }
        // the only shown camera in an area that holds a hidden onvif camera is moved by that one
        let perArea = Dictionary(grouping: cameras.compactMap(\.area)) { $0 }
        let cams = cameras.map { c in
            var t = c.t
            if t.ptz == nil, let a = c.area, perArea[a]?.count == 1 { t.ptz = hiddenOnvif[a] }
            return t
        }
        func sorted(_ t: [Tile]) -> [Tile] {
            t.sorted { $0.reading != $1.reading ? !$0.reading : $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        }
        var home: [Section] = []
        if !scenes.isEmpty { home.append(Section(key: "scenes", name: "Scenes", tiles: sorted(scenes))) }
        for a in areas { if let t = inArea[a.id] { home.append(Section(key: "area:" + a.id, name: a.name, tiles: sorted(t))) } }
        if !other.isEmpty { home.append(Section(key: "other", name: "Other", tiles: sorted(other))) }
        return (home, sorted(cams))
    }

    static func parseEntityReg(_ r: Any?) -> [String: Reg] {
        let list = (r as? [String: Any])?["entities"] as? [[String: Any]] ?? []
        var out: [String: Reg] = [:]
        for e in list {
            guard let id = e["ei"] as? String, shown(id) else { continue }
            out[id] = Reg(device: e["di"] as? String, area: e["ai"] as? String, hidden: (e["hb"] as? Bool) == true,
                          category: e["ec"] != nil && !(e["ec"] is NSNull), pl: e["pl"] as? String, dp: (e["dp"] as? NSNumber)?.intValue)
        }
        return out
    }

    static func tapAction(_ t: Tile) -> TapAction {
        if t.unavailable { return .none }
        let s = t.s
        switch t.domain {
        case "light", "switch", "input_boolean", "fan", "remote", "humidifier": return .call("toggle", optimistic: s == "on" ? "off" : "on")
        case "cover": return .call("toggle", optimistic: ["open", "opening"].contains(s) ? "closing" : "opening")
        case "valve": return .call("toggle", optimistic: ["open", "opening"].contains(s) ? "closed" : "open")
        case "lock":
            switch s {
            case "locked": return .confirmUnlock
            case "unlocked", "open", "jammed": return .call("lock", optimistic: "locking")
            default: return .none
            }
        case "button", "input_button": return .call("press")
        case "scene", "script": return .call("turn_on")
        case "media_player":
            if s == "playing" || s == "paused" { return .call("media_play_pause") }
            return s == "off" && t.has(128) ? .call("turn_on") : .sheet
        case "vacuum":
            if s == "cleaning" { return .call(t.has(4) ? "pause" : "return_to_base") }
            return t.has(8192) ? .call("start") : .sheet
        case "lawn_mower":
            if s == "mowing" { return t.has(2) ? .call("pause") : .sheet }
            return t.has(1) ? .call("start_mowing") : .sheet
        case "select", "input_select": return .menu
        case "siren", "climate", "water_heater", "alarm_control_panel", "number", "input_number": return .sheet
        default: return .none
        }
    }

    /// "On"-like tiles (column "Active"); readings never.
    static func active(_ t: Tile) -> Bool {
        if t.unavailable { return false }
        switch t.domain {
        case "light", "switch", "input_boolean", "fan", "siren", "remote", "humidifier": return t.s == "on"
        case "cover", "valve": return ["open", "opening"].contains(t.s)
        case "lock": return ["unlocked", "open", "jammed"].contains(t.s)
        case "climate", "water_heater": return t.s != "off"
        case "media_player": return t.s == "playing"
        case "vacuum": return t.s == "cleaning"
        case "lawn_mower": return t.s == "mowing"
        case "alarm_control_panel": return t.s.hasPrefix("armed") || t.s == "triggered"
        default: return false
        }
    }

    static func needsRefresh(token: String?, expiry: Date, now: Date = .now) -> Bool {
        token == nil || expiry.timeIntervalSince(now) < 60
    }

    /// Trim, drop trailing `/`; no scheme → https first, then http.
    static func candidates(_ raw: String) -> [String] {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while s.hasSuffix("/") { s.removeLast() }
        if s.isEmpty { return [] }
        return s.contains("://") ? [s] : ["https://" + s, "http://" + s]
    }

    /// A state as a label: `_` → space, first letter capitalized ("armed_home" → "Armed home").
    static func label(_ s: String) -> String {
        let x = s.replacingOccurrences(of: "_", with: " ")
        return x.prefix(1).uppercased() + x.dropFirst()
    }

    /// 21.0 → "21", 21.5 → "21.5", 21.1 + 0.1 → "21.2"; with `dp`, exactly that many decimals.
    static func fmt(_ d: Double, dp: Int? = nil) -> String {
        if let dp { return String(format: "%.\(max(dp, 0))f", d) }
        let r = abs(d) < 1e9 ? (d * 1e6).rounded() / 1e6 : d // drop float noise from adding steps
        return r == r.rounded() && abs(r) < 1e15 ? String(Int(r)) : String(r)
    }

    static let binaryWords: [String: (on: String, off: String)] = {
        var w: [String: (String, String)] = [:]
        for k in ["door", "window", "opening", "garage_door"] { w[k] = ("Open", "Closed") }
        for k in ["motion", "occupancy", "presence"] { w[k] = ("Detected", "Clear") }
        for k in ["smoke", "gas", "carbon_monoxide", "problem", "safety", "tamper"] { w[k] = ("Detected", "OK") }
        w["moisture"] = ("Wet", "Dry"); w["lock"] = ("Unlocked", "Locked"); w["battery"] = ("Low", "OK")
        w["connectivity"] = ("Connected", "Disconnected")
        return w
    }()

    static func stateText(_ t: Tile) -> String {
        if t.unavailable { return "Unavailable" }
        let s = label(t.s)
        let unit = t.str("unit_of_measurement").map { " " + $0 } ?? ""
        /// " · 21.5 °C" from a temperature attribute (nothing when it's missing).
        func temp(_ k: String) -> String {
            t.num(k).map { " · " + fmt($0) + (t.str("temperature_unit").map { " " + $0 } ?? "") } ?? ""
        }
        switch t.domain {
        case "light": return t.s == "on" ? (t.brightness.map { "On · \(Int((Double($0) / 255 * 100).rounded()))%" } ?? "On") : s
        case "fan": return t.s == "on" ? (t.percentage.map { "On · \($0)%" } ?? "On") : s
        case "cover", "valve": return t.position.map { "\(s) · \($0)%" } ?? s
        case "button", "input_button": return "Press"
        case "scene": return "Activate"
        case "script": return t.s == "on" ? "Running" : "Run"
        case "climate": return s + temp("current_temperature")
        case "water_heater": return label(t.str("operation_mode") ?? t.s) + temp("temperature")
        case "humidifier": return t.s == "on" ? (t.int("humidity").map { "On · \($0)%" } ?? "On") : s
        case "media_player": return t.s == "playing" || t.s == "paused" ? (t.str("media_title") ?? s) : s
        case "number", "input_number": return (Double(t.s).map { fmt($0) } ?? t.s) + unit
        case "select", "input_select": return t.s
        case "alarm_control_panel": return t.s == "armed_custom_bypass" ? "Armed custom" : s
        case "sensor":
            guard let d = Double(t.s) else { return t.s }
            return (t.dp.map { fmt(d, dp: $0) } ?? t.s) + unit
        case "binary_sensor":
            let w = binaryWords[t.str("device_class") ?? ""] ?? ("On", "Off")
            return t.s == "on" ? w.on : w.off
        case "weather":
            return (t.s == "partlycloudy" ? "Partly cloudy" : label(t.s.replacingOccurrences(of: "-", with: " "))) + temp("temperature")
        default: return s
        }
    }
}

// MARK: - Model

@MainActor @Observable final class Ha {
    // Signed-in account (Keychain): base URL + refresh token. The access token lives in memory only.
    private(set) var base: String?
    @ObservationIgnored private var refresh: String?
    @ObservationIgnored var access: String?
    @ObservationIgnored var expiry = Date.distantPast

    var conn = Conn.connecting
    /// Sections as Home Assistant arranges them (also what the snapshot holds); `rooms` applies the layout.
    var home: [Section] = []
    private(set) var layout = Layout.parse(UserDefaults.standard.string(forKey: "layout"))
    var rooms: [Room] { Self.arrange(home, layout) }
    var cameras: [Tile] = []
    var userName: String?
    var signInMessage: String?
    /// The client certificate's name (mTLS); nil = none.
    private(set) var certName: String?
    var needsCode = false
    var toast: String?
    @ObservationIgnored private var toastShown = 0 // each show restarts the timer, the same message again included
    var unlockAsk: Tile?
    var flashing: String?

    @ObservationIgnored private var states: [String: Entity] = [:]
    @ObservationIgnored private var reg: [String: Reg]?
    @ObservationIgnored private var deviceArea: [String: String]?
    @ObservationIgnored private var areas: [(id: String, name: String)]?
    @ObservationIgnored private var gotStates = false
    @ObservationIgnored private var ws: URLSessionWebSocketTask?
    @ObservationIgnored private var nextId = 0
    @ObservationIgnored private var subId = 0
    @ObservationIgnored private var lastPong = 0
    @ObservationIgnored private var waiting: [Int: CheckedContinuation<Any?, Error>] = [:]
    @ObservationIgnored private var loop: Task<Void, Never>?
    @ObservationIgnored private var pending: [String: (server: String, gen: Int)] = [:]
    @ObservationIgnored private var gen = 0
    @ObservationIgnored private var flowId: String?
    @ObservationIgnored private var flowBase: String?
    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var pathSeen = false
    @ObservationIgnored private var lastInterface: String?
    @ObservationIgnored private var wasConnected = false
    @ObservationIgnored var onSync: (() -> Void)?  // Debug hooks
    /// Unit tests run inside the app: never connect there.
    @ObservationIgnored let testing = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil

    var signedIn: Bool { base != nil }
    var connected: Bool { conn == .connected }

    init() {
        if let acc = Self.keychain() { base = acc["base"]; refresh = acc["refresh"] }
        if let c = Self.keychain("cert"), let d = Data(base64Encoded: c["p12"] ?? ""), let id = ClientCert.identity(d, c["password"] ?? "") {
            ClientCert.shared.use(id); certName = ClientCert.name(id)
        }
        if base != nil, let d = try? Data(contentsOf: Self.snapshotURL), let s = try? JSONDecoder().decode(Snapshot.self, from: d) {
            home = s.home; cameras = s.cameras
        }
        monitor.pathUpdateHandler = { p in
            Task { @MainActor in
                let iface = p.availableInterfaces.first?.name
                defer { ha.lastInterface = iface }
                if !ha.pathSeen { ha.pathSeen = true; return } // fires once at start
                // a new network (Wi-Fi → cellular) leaves the old socket dead but "connected" until the ping times out
                if p.status == .satisfied, ha.conn != .connected || iface != ha.lastInterface { ha.reconnect() }
            }
        }
        monitor.start(queue: .main)
    }

    func tile(_ id: String) -> Tile? {
        for r in rooms { if let p = r.tiles.first(where: { $0.id == id }) { return p.t } } // a moved tile's full name
        return cameras.first { $0.id == id }
    }

    /// Applies an editor change and saves it at once (only "Export layout" hands it out, when the user asks).
    func edit(_ change: (inout Layout) -> Void) {
        change(&layout)
        if let d = try? JSONEncoder().encode(layout) { UserDefaults.standard.set(String(decoding: d, as: UTF8.self), forKey: "layout") }
    }

    /// The light sheet's palette: one list for every light, kept on sign-out.
    private(set) var palette = Ha.parsePalette(UserDefaults.standard.string(forKey: "palette"))
    func savePalette(_ p: [String]) {
        palette = p
        if let d = try? JSONEncoder().encode(p) { UserDefaults.standard.set(String(decoding: d, as: UTF8.self), forKey: "palette") }
    }

    /// The tab the app opens on: home, favorites or cameras.
    var startTab = UserDefaults.standard.string(forKey: "startTab") ?? "home" {
        didSet { UserDefaults.standard.set(startTab, forKey: "startTab") }
    }

    func resetLayout() {
        layout = Layout()
        UserDefaults.standard.removeObject(forKey: "layout")
    }

    // MARK: Connection lifecycle

    /// Starts the connect loop if signed in and not already running.
    func connect() {
        guard signedIn, loop == nil, !testing else { return }
        loop = Task { await run() }
    }

    /// Closes the socket (going to the background) and saves the snapshot.
    func disconnect() {
        ws?.cancel(with: .goingAway, reason: nil)
        loop?.cancel(); loop = nil
        conn = .connecting
        saveSnapshot()
    }

    /// Drops the current attempt (and its backoff) and connects again now.
    func reconnect() {
        guard signedIn, !testing, loop != nil else { return }
        ws?.cancel(with: .goingAway, reason: nil)
        let old = loop
        old?.cancel()
        loop = Task { await old?.value; await run() }
    }

    private func run() async {
        var delay = 1.0, retriedAuth = false
        while !Task.isCancelled, signedIn {
            wasConnected = false
            do {
                try await session()
            } catch HaError.signedOut {
                signOut(revoke: false, ended: true); return
            } catch HaError.authInvalid {
                if retriedAuth { signOut(revoke: false, ended: true); return }
                retriedAuth = true; access = nil // refresh and retry once, right away
                continue
            } catch {
                logger.info("connect failed: \(error.localizedDescription, privacy: .public)")
            }
            if Task.isCancelled { return }
            if wasConnected { delay = 1; retriedAuth = false }
            conn = .failed
            try? await Task.sleep(for: .seconds(delay))
            delay = min(delay * 2, 30)
        }
    }

    private func session() async throws {
        let token = try await accessToken()
        guard let base, let url = URL(string: base.replacingOccurrences(of: "http", with: "ws", options: .anchored) + "/api/websocket")
        else { throw HaError.signedOut }
        let task = ClientCert.shared.session.webSocketTask(with: url)
        task.maximumMessageSize = 64 << 20 // the first states event of a big home is several MB
        ws = task; task.resume()
        var heartbeat: Task<Void, Never>?
        defer {
            heartbeat?.cancel(); task.cancel(with: .goingAway, reason: nil)
            if ws === task { ws = nil }
            for c in waiting.values { c.resume(throwing: HaError.offline) }
            waiting = [:]
            if conn == .connected { conn = .connecting; saveSnapshot() }
        }
        while true {
            let msg = try await task.receive()
            guard case .string(let text) = msg, let m = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any]
            else { continue }
            let id = m["id"] as? Int ?? 0
            switch m["type"] as? String {
            case "auth_required": raw(["type": "auth", "access_token": token])
            case "auth_invalid": logger.info("auth_invalid"); throw HaError.authInvalid
            case "auth_ok":
                logger.info("connected"); conn = .connected; wasConnected = true; nextId = 0; lastPong = 0; gotStates = false; reg = nil; deviceArea = nil; areas = nil
                subId = send(["type": "subscribe_entities"])
                fetchRegistries()
                heartbeat = Task { [weak self] in
                    while !Task.isCancelled {
                        try? await Task.sleep(for: .seconds(10)) // + 10 s pong wait = a ping every 20 s
                        guard let self, !Task.isCancelled else { return }
                        let ping = self.send(["type": "ping"])
                        try? await Task.sleep(for: .seconds(10))
                        if !Task.isCancelled, self.lastPong < ping { logger.info("no pong"); task.cancel(with: .goingAway, reason: nil); return }
                    }
                }
            case "event" where id == subId:
                if let ev = m["event"] as? [String: Any] { handle(ev) }
            case "pong": lastPong = max(lastPong, id)
            case "result":
                guard let c = waiting.removeValue(forKey: id) else { continue }
                if m["success"] as? Bool == true { c.resume(returning: m["result"]) }
                else { c.resume(throwing: HaError.server(((m["error"] as? [String: Any])?["message"] as? String) ?? "Failed")) }
            default: break
            }
        }
    }

    private func fetchRegistries() {
        Task {
            async let e = call(["type": "config/entity_registry/list_for_display"])
            async let d = call(["type": "config/device_registry/list"])
            async let a = call(["type": "config/area_registry/list"])
            async let u = call(["type": "auth/current_user"])
            guard let e = try? await e, let d = try? await d, let a = try? await a else { return }
            reg = Self.parseEntityReg(e)
            var da: [String: String] = [:]
            for x in d as? [[String: Any]] ?? [] { if let id = x["id"] as? String, let ar = x["area_id"] as? String { da[id] = ar } }
            deviceArea = da
            areas = (a as? [[String: Any]] ?? []).compactMap { x in
                (x["area_id"] as? String).map { ($0, x["name"] as? String ?? $0) }
            }
            userName = ((try? await u) as? [String: Any])?["name"] as? String
            rebuild(sync: true)
        }
    }

    private func handle(_ ev: [String: Any]) {
        if !gotStates, ev["a"] != nil { states = [:] } // a new subscription starts with every entity: replace, don't merge
        for id in Self.apply(ev, to: &states) { pending[id] = nil }
        let first = !gotStates
        gotStates = true
        rebuild(sync: first)
    }

    private func rebuild(sync: Bool = false) {
        guard gotStates, let reg, let deviceArea, let areas else { return }
        let r = Self.build(states: states, reg: reg, deviceArea: deviceArea, areas: areas)
        if r.home != home { home = r.home }
        if r.cameras != cameras { cameras = r.cameras }
        if sync { saveSnapshot(); onSync?(); onSync = nil }
    }

    // MARK: Commands

    @discardableResult private func send(_ m: [String: Any]) -> Int {
        nextId += 1
        var m = m; m["id"] = nextId
        raw(m)
        return nextId
    }

    private func raw(_ m: [String: Any]) {
        guard let d = try? JSONSerialization.data(withJSONObject: m), let s = String(data: d, encoding: .utf8) else { return }
        ws?.send(.string(s)) { e in if let e { logger.info("send failed: \(e.localizedDescription, privacy: .public)") } }
    }

    /// Sends a command and waits for its `result`.
    func call(_ m: [String: Any]) async throws -> Any? {
        guard ws != nil, connected else { throw HaError.offline }
        let id = send(m)
        return try await withCheckedThrowingContinuation { waiting[id] = $0 }
    }

    /// The tile tap (SPEC "Tap behavior").
    /// Sheets and menus are opened by the tile itself.
    func tap(_ t: Tile) {
        guard connected else { return }
        switch Self.tapAction(t) {
        case .confirmUnlock: unlockAsk = t
        case .call(let s, let o):
            if t.stateless { flash(t.id) }
            service(t.id, t.domain, s, optimistic: o)
        case .sheet, .menu, .none: break
        }
    }

    func unlock(_ t: Tile) { service(t.id, "lock", "unlock", optimistic: "unlocking") }

    /// `call_service` with an optional optimistic state; reverted after 5 s without confirmation or on failure.
    func service(_ id: String, _ domain: String, _ service: String, _ data: [String: Any] = [:], optimistic: String? = nil) {
        guard connected else { return }
        var g = 0
        if let o = optimistic, let e = states[id] {
            gen += 1; g = gen
            pending[id] = (pending[id]?.server ?? e.s, g)
            states[id]?.s = o
            rebuild()
            Task { try? await Task.sleep(for: .seconds(5)); revert(id, g) }
        }
        Task {
            do { _ = try await call(["type": "call_service", "domain": domain, "service": service, "service_data": data, "target": ["entity_id": id]]) }
            catch { if g > 0 { revert(id, g) }; show(error.localizedDescription) }
        }
    }

    private func revert(_ id: String, _ g: Int) {
        guard let p = pending[id], p.gen == g else { return }
        pending[id] = nil
        states[id]?.s = p.server
        rebuild()
    }

    private func flash(_ id: String) {
        flashing = id
        Task { try? await Task.sleep(for: .milliseconds(350)); if flashing == id { flashing = nil } }
    }

    func show(_ message: String, seconds: Double = 3) {
        toast = message
        toastShown += 1
        let n = toastShown
        Task { try? await Task.sleep(for: .seconds(seconds)); if toastShown == n { toast = nil } }
    }

    // MARK: Auth

    func accessToken(force: Bool = false) async throws -> String {
        if !force, let access, !Self.needsRefresh(token: access, expiry: expiry) { return access }
        guard let base, let refresh else { throw HaError.signedOut }
        let (data, code) = try await post(base + "/auth/token", form: ["grant_type": "refresh_token", "refresh_token": refresh, "client_id": clientId])
        if code == 400 { throw HaError.signedOut }
        guard code == 200, let t = Self.obj(data)?["access_token"] as? String else { throw HaError.server("HTTP \(code)") }
        access = t
        expiry = .now + ((Self.obj(data)?["expires_in"] as? Double) ?? 1800)
        return t
    }

    /// Step 1–2 of the login flow; finds the server first (https, then http).
    func signIn(server: String, user: String, password: String) async {
        signInMessage = nil; needsCode = false; flowId = nil
        var found: String?
        for c in Self.candidates(server) {
            guard let u = URL(string: c + "/auth/providers") else { continue }
            var req = URLRequest(url: u); req.timeoutInterval = 6
            guard let res = try? await ClientCert.shared.session.data(for: req), (res.1 as? HTTPURLResponse)?.statusCode == 200 else { continue }
            found = c
            guard let j = try? JSONSerialization.jsonObject(with: res.0) else { signInMessage = "Something else answered instead of Home Assistant, like a login page. If your server asks for a client certificate, tap Use a client certificate."; return }
            let list = (j as? [String: Any])?["providers"] as? [[String: Any]] ?? j as? [[String: Any]] ?? []
            if !list.contains(where: { $0["type"] as? String == "homeassistant" }) {
                signInMessage = "This server needs a sign-in method Homestill doesn't support yet."; return
            }
            break
        }
        guard let found else { signInMessage = "Can't reach Home Assistant at this address."; return }
        flowBase = found
        do {
            let (d, _) = try await post(found + "/auth/login_flow", json: ["client_id": clientId, "handler": ["homeassistant", NSNull()], "redirect_uri": clientId])
            guard let f = Self.obj(d), let id = f["flow_id"] as? String else { signInMessage = "Unexpected answer from Home Assistant."; return }
            flowId = id
            await step(["client_id": clientId, "username": user, "password": password])
        } catch { signInMessage = error.localizedDescription }
    }

    func submitCode(_ code: String) async { await step(["client_id": clientId, "code": code]) }

    private func step(_ body: [String: Any]) async {
        guard let base = flowBase, let flowId else { return }
        do {
            let (d, _) = try await post(base + "/auth/login_flow/" + flowId, json: body)
            // anything but a form or success ends this flow (e.g. HA restarted: "Invalid flow specified"): back to the password
            guard let f = Self.obj(d) else { self.flowId = nil; needsCode = false; signInMessage = "Unexpected answer from Home Assistant."; return }
            switch (f["type"] as? String, f["step_id"] as? String) {
            case ("create_entry", _):
                guard let code = f["result"] as? String else { return }
                let (td, status) = try await post(base + "/auth/token", form: ["grant_type": "authorization_code", "code": code, "client_id": clientId])
                guard status == 200, let t = Self.obj(td), let a = t["access_token"] as? String, let r = t["refresh_token"] as? String
                else { signInMessage = "Sign-in failed (HTTP \(status))."; return }
                access = a; expiry = .now + ((t["expires_in"] as? Double) ?? 1800)
                refresh = r; Self.saveKeychain(["base": base, "refresh": r])
                needsCode = false; signInMessage = nil; conn = .connecting
                self.base = base
                connect()
            case ("form", "select_mfa_module"):
                let opts = ((f["data_schema"] as? [[String: Any]])?.first?["options"]) as? [Any]
                let first = (opts?.first as? [Any])?.first ?? opts?.first
                await step(["client_id": clientId, "multi_factor_auth_module": first ?? NSNull()])
            case ("form", let s):
                let err = (f["errors"] as? [String: Any])?["base"] as? String
                if s == "mfa" { needsCode = true }
                signInMessage = switch err {
                case nil: nil
                case "invalid_auth": "Wrong username or password."
                case "invalid_code": "Wrong code."
                case let e?: e
                }
            case ("abort", _):
                self.flowId = nil; needsCode = false
                signInMessage = f["reason"] as? String ?? "Sign-in was aborted."
            default:
                self.flowId = nil; needsCode = false
                signInMessage = f["message"] as? String ?? "Unexpected answer from Home Assistant."
            }
        } catch { signInMessage = error.localizedDescription }
    }

    /// Revokes the refresh token (best effort), wipes storage and caches. A session that `ended` keeps the Home layout.
    func signOut(revoke: Bool = true, ended: Bool = false) {
        let (b, r) = (base, refresh)
        // started now, on the session that still has the certificate (useCert(nil) below invalidates it once its tasks finish)
        if revoke, let b, let r, let req = Self.request(b + "/auth/token", form: ["token": r, "action": "revoke"]) {
            ClientCert.shared.session.dataTask(with: req) { _, res, _ in
                logger.info("revoke: HTTP \((res as? HTTPURLResponse)?.statusCode ?? -1, privacy: .public)")
            }.resume()
        }
        ws?.cancel(with: .goingAway, reason: nil)
        loop?.cancel(); loop = nil
        base = nil; refresh = nil; access = nil; expiry = .distantPast
        states = [:]; reg = nil; deviceArea = nil; areas = nil; gotStates = false; pending = [:]
        home = []; cameras = []; userName = nil; unlockAsk = nil
        conn = .connecting; needsCode = false; signInMessage = ended ? HaError.signedOut.errorDescription : nil
        Self.saveKeychain(nil)
        try? FileManager.default.removeItem(at: Self.snapshotURL)
        if !ended { resetLayout(); startTab = "home"; _ = useCert(nil) } // a session that ended keeps the layout, the start tab and the certificate
    }

    /// Imports a .p12 / .pfx as the client certificate (nil removes it); returns an error to show.
    func useCert(_ p12: Data?, password: String = "") -> String? {
        var id: SecIdentity?
        if let p12 {
            id = ClientCert.identity(p12, password)
            if id == nil { return "Wrong password, or that file has no certificate with its key." }
            Self.saveKeychain(["p12": p12.base64EncodedString(), "password": password], account: "cert")
        } else { Self.saveKeychain(nil, account: "cert") }
        ClientCert.shared.use(id); certName = id.flatMap(ClientCert.name)
        reconnect()
        return nil
    }

    // MARK: HTTP

    private func post(_ url: String, json: [String: Any]? = nil, form: [String: String]? = nil) async throws -> (Data, Int) {
        guard let req = Self.request(url, json: json, form: form) else { throw HaError.server("Bad URL") }
        let (d, r) = try await ClientCert.shared.session.data(for: req)
        return (d, (r as? HTTPURLResponse)?.statusCode ?? 0)
    }

    static func request(_ url: String, json: [String: Any]? = nil, form: [String: String]? = nil) -> URLRequest? {
        guard let u = URL(string: url) else { return nil }
        var req = URLRequest(url: u); req.httpMethod = "POST"; req.timeoutInterval = 15
        if let json {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try? JSONSerialization.data(withJSONObject: json)
        } else if let form {
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(formBody(form).utf8)
        }
        return req
    }

    static func formBody(_ f: [String: String]) -> String {
        let ok = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")
        return f.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value.addingPercentEncoding(withAllowedCharacters: ok) ?? "")" }.joined(separator: "&")
    }

    static func obj(_ d: Data) -> [String: Any]? { (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] }

    // MARK: Storage

    struct Snapshot: Codable { var home: [Section]; var cameras: [Tile] }
    static let snapshotURL = URL.cachesDirectory.appending(path: "home.json")

    func saveSnapshot() {
        guard signedIn, !home.isEmpty || !cameras.isEmpty, let d = try? JSONEncoder().encode(Snapshot(home: home, cameras: cameras)) else { return }
        try? d.write(to: Self.snapshotURL, options: .atomic)
    }

    private static func kq(_ account: String) -> [String: Any] { [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "homestill", kSecAttrAccount as String: account] }

    /// "account": base URL + refresh token; "cert": the client certificate's .p12 (base64) + its password.
    static func keychain(_ account: String = "account") -> [String: String]? {
        var q = kq(account); q[kSecReturnData as String] = true
        var r: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &r) == errSecSuccess, let d = r as? Data else { return nil }
        return try? JSONDecoder().decode([String: String].self, from: d)
    }

    static func saveKeychain(_ v: [String: String]?, account: String = "account") {
        SecItemDelete(kq(account) as CFDictionary)
        guard let v else { return }
        var q = kq(account)
        q[kSecValueData as String] = try? JSONEncoder().encode(v)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }
}

/// The client certificate (mTLS), shown to any server that asks for one: every request and the WebSocket go through `session`.
final class ClientCert: NSObject, URLSessionDelegate, @unchecked Sendable {
    static let shared = ClientCert()
    private(set) var identity: SecIdentity?
    private(set) var session = URLSession(configuration: .default)

    /// A new session per certificate, so no connection or TLS session from before is reused.
    func use(_ id: SecIdentity?) {
        identity = id
        let old = session
        session = URLSession(configuration: .default, delegate: self, delegateQueue: nil)
        old.finishTasksAndInvalidate()
    }

    func urlSession(_ session: URLSession, didReceive c: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        guard c.protectionSpace.authenticationMethod == NSURLAuthenticationMethodClientCertificate, let identity else { return (.performDefaultHandling, nil) }
        return (.useCredential, URLCredential(identity: identity, certificates: nil, persistence: .forSession))
    }

    static func identity(_ p12: Data, _ password: String) -> SecIdentity? {
        var items: CFArray?
        guard SecPKCS12Import(p12 as CFData, [kSecImportExportPassphrase as String: password] as CFDictionary, &items) == errSecSuccess,
              let id = (items as? [[String: Any]])?.first?[kSecImportItemIdentity as String] else { return nil }
        return (id as! SecIdentity)
    }

    static func name(_ id: SecIdentity) -> String? {
        var c: SecCertificate?
        SecIdentityCopyCertificate(id, &c)
        return c.flatMap { SecCertificateCopySubjectSummary($0) as String? }
    }
}
