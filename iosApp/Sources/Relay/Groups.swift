import Foundation

// Each group uses the authenticated owner connection. Roster entries are never contacts.
struct AppleGroup: Codable, Identifiable, Sendable {
  typealias Member = ChatEvent.Participant
  let id: String
  let name: String
  let owner: String?
  let me: String
  var mls: MLSDelivery?
  var epoch = 0
  var joined = false
  var closed = false
  var members = [Member]()
  var generations = [String: Int]()
  var lines = [Line]()
  var early = EarlyChanges()
  var outbox = [Envelope]()
  /// This profile's name here, once its own has changed.
  var shownAs: String?
  struct Envelope: Codable, Sendable {
    let token: String
    let to: String
    let event: ChatEvent
  }

  private mutating func enqueue(_ event: ChatEvent, to: String) {
    var copy = event
    copy.generation = owner == nil ? generations[to] : epoch
    outbox.append(Envelope(token: UUID().uuidString, to: to, event: copy))
  }
  private mutating func distribute(_ event: ChatEvent, except: String = "") {
    if let owner {
      enqueue(event, to: owner)
      return
    }
    for member in members where member.active && member.id != except {
      enqueue(event, to: member.id)
    }
  }
  private mutating func roster(_ display: String) {
    let list = [Member(id: "owner", name: shownAs ?? display, active: true)] + members.filter { $0.active }
    distribute(ChatEvent(type: "roster", group: id, members: list))
  }
  mutating func invite(_ person: String, name: String) throws {
    guard owner == nil, !closed, members.count < 20, !members.contains(where: { $0.id == person })
    else { throw DeviceError.invalid }
    members.append(Member(id: person, name: name, active: false))
    if let mls {
      guard !mls.direct || members.count == 1 else { throw DeviceError.invalid }
      control(
        "mlsInvite",
        MLSFields(name: self.name, route: mls.route, direct: mls.direct, card: mls.card), to: person
      )
      return
    }
    enqueue(ChatEvent(type: "invite", group: id, title: self.name, author: person), to: person)
  }
  mutating func join() throws {
    guard let owner, !joined, !closed else { throw DeviceError.invalid }
    if mls != nil {
      try mls?.begin(owner: false)
      return
    }
    joined = true
    enqueue(ChatEvent(type: "join", group: id), to: owner)
  }
  mutating func expel(_ person: String, display: String, notify: Bool = true) {
    guard owner == nil, !closed, members.contains(where: { $0.id == person }) else { return }
    members.removeAll { $0.id == person }
    outbox.removeAll { $0.to == person }
    if mls != nil {
      do { try mls?.remove(person) } catch {
        close()
        return
      }
      if notify { control("mlsClose", MLSFields(), to: person) }
      announce()
      return
    }
    if notify { enqueue(ChatEvent(type: "close", group: id), to: person) }
    generations[person, default: 0] += 1
    roster(display)
  }
  mutating func close() {
    guard !closed else { return }
    if var mls {
      if let owner {
        control("mlsLeave", MLSFields(), to: owner)
      } else {
        for member in members { control("mlsClose", MLSFields(), to: member.id) }
      }
      closed = true
      mls.checkpoint = nil
      mls.upload = nil
      mls.pending = owner == nil ? [.init(command: MLSCommand(action: "close", group: mls.route))] : []
      self.mls = mls
      return
    }
    if let owner {
      enqueue(ChatEvent(type: "leave", group: id), to: owner)
    } else {
      for m in members { enqueue(ChatEvent(type: "close", group: id), to: m.id) }
    }
    closed = true
  }

  private mutating func apply(_ e: ChatEvent, from: String, name: String) -> Bool {
    guard (0...9_007_199_254_740_991).contains(e.revision ?? 0), UUID(uuidString: e.id) != nil,
      e.file?.valid != false, (try? e.encoded()) != nil
    else {
      return false
    }
    if let i = lines.firstIndex(where: { $0.id == e.id }) {
      guard lines[i].author == from, !lines[i].body.isEmpty else { return false }
      if e.type == "recall" {
        lines[i].body = ""
        lines[i].file = nil
        return true
      }
      guard e.type == "move" else { return false }
      if let revision = lines[i].revision, revision >= (e.revision ?? 0) { return false }
      lines[i].revision = e.revision
      lines[i].topic = e.topic
      lines[i].title = e.title
      return true
    }
    if e.type != "text" { return early.save(e, from: from) }
    guard e.type == "text", !e.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
      return false
    }
    lines.append(
      Line(
        id: e.id, topic: e.topic, title: e.title, body: e.body, outgoing: from == me, file: e.file,
        replyTo: e.replyTo, author: from, writer: name, localTime: Date()))
    early.resolve(&lines[lines.count - 1], from: from)
    return true
  }
  mutating func send(_ input: ChatEvent, display known: String) throws {
    let display = shownAs ?? known
    var event = input
    event.group = id
    event.author = me
    event.writer = display
    guard joined, !closed, apply(event, from: me, name: display) else { throw DeviceError.invalid }
    if mls != nil { try mls?.post(event) } else { distribute(event) }
  }
  mutating func receive(_ e: ChatEvent, from peer: String, name: String, display: String) {
    guard mls == nil, !closed, id == e.group else { return }
    let generation = e.generation ?? 0
    if let owner {
      guard peer == owner, generation == epoch else { return }
      if e.type == "close" {
        closed = true
        outbox.removeAll()
        return
      }
      guard joined else { return }
      if e.type == "roster" {
        let ids = Set(e.members.map { $0.id })
        guard e.members.count <= 21, ids.count == e.members.count, ids.contains("owner"),
          ids.contains(me),
          e.members.allSatisfy({ $0.active && $0.name.utf16.count <= 40 && $0.id.utf16.count <= 36 }
          )
        else { return }
        members = e.members
      } else if let member = members.first(where: { $0.id == e.author && $0.active && $0.id != me })
      {
        _ = apply(e, from: member.id, name: member.name)
      }
      return
    }
    guard generation == (generations[peer] ?? 0),
      let i = members.firstIndex(where: { $0.id == peer })
    else { return }
    if e.type == "join" {
      if !members[i].active {
        members[i].active = true
        roster(display)
      }
    } else if e.type == "leave" {
      expel(peer, display: display, notify: false)
    } else if members[i].active {
      let text = e.type == "text"
      let safe = ChatEvent(
        type: e.type, group: id, id: e.id, topic: e.topic, title: e.title,
        body: text ? e.body : "", author: peer, writer: name, replyTo: text ? e.replyTo : "",
        file: text ? e.file : nil, revision: e.revision)
      if apply(safe, from: peer, name: name) { distribute(safe, except: peer) }
    }
  }
}

struct GroupBook: Codable, Sendable {
  var groups = [String: AppleGroup]()
  private var positions = [String: Int]()
  var profile: MLSProfile?
  var pins: [String: String]?

  func needsUpdate(_ view: PeerView, from peer: String) -> Bool {
    (positions[peer] ?? 0) < view.messages.count
  }
  mutating func consume(_ view: PeerView, from peer: String, display: String, local: Bool = true) {
    guard view.ready, let name = view.name else { return }
    let offset = positions[peer] ?? 0
    for message in view.messages.dropFirst(offset) where !message.outgoing {
      if let e = try? JSONDecoder().decode(MLSControl.self, from: Data(message.body.utf8)),
        e.type.hasPrefix("mls")
      {
        if local && MLSDelivery.available { try? enrollment(e, from: peer, display: display) }
        continue
      }
      guard let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(message.body.utf8)),
        UUID(uuidString: e.group) != nil, e.group == e.group.lowercased(),
        (0...9_007_199_254_740_991).contains(e.generation ?? 0)
      else { continue }
      guard groups[e.group]?.mls == nil else { continue }
      if e.type == "invite" {
        let epoch = e.generation ?? 0
        guard UUID(uuidString: e.author) != nil, (1...64).contains(e.title.utf16.count) else {
          continue
        }
        if let old = groups[e.group], old.owner != peer || old.me != e.author || old.epoch >= epoch
        {
          continue
        }
        var g = AppleGroup(id: e.group, name: e.title, owner: peer, me: e.author, epoch: epoch)
        g.lines = groups[e.group]?.lines ?? []
        g.members = [.init(id: "owner", name: name, active: true)]
        groups[e.group] = g
      } else {
        groups[e.group]?.receive(e, from: peer, name: name, display: display)
      }
    }
    positions[peer] = view.messages.count
  }
}

extension AppleGroup {
  private mutating func control(_ type: String, _ fields: MLSFields, to: String) {
    enqueue(ChatEvent(type: type, group: id, foundation: fields), to: to)
  }
  fileprivate mutating func announce() {
    guard let mls else { return }
    let update = MLSFields(roster: mls.roster)
    for member in members where member.active { control("mlsRoster", update, to: member.id) }
  }
  mutating func sent(_ pending: MLSDelivery.Pending, conflict: Bool) {
    if conflict, let id = pending.localMessage,
      let i = lines.firstIndex(where: { $0.id == id && $0.outgoing })
    {
      lines[i].deliveryUnconfirmed = true
    }
    mls?.pending.removeFirst()
    if let owner, let mls, let wire = mls.offer {
      control("mlsOffer", MLSFields(card: mls.card, wire: wire, target: mls.target), to: owner)
      self.mls?.offer = nil
    }
  }
  mutating func accept(_ packet: MLSPacket) throws {
    if let event = try mls?.receive(packet.wire, joined: joined) {
      if event.type == "edit" {
        if let i = lines.firstIndex(where: {
          $0.id == event.id && $0.author == event.author && !$0.body.isEmpty
        }) {
          lines[i].body = event.body
        }
      } else {
        _ = apply(event, from: event.author, name: event.writer)
      }
    }
    joined = true
    mls?.ack = packet.id
  }
}

extension GroupBook {
  mutating func identity(_ name: String) throws -> MLSProfile {
    if let profile { return profile.named(name) }
    let generated = try MLSProfile(name)
    profile = generated
    return generated
  }
  private mutating func enrollment(_ e: MLSControl, from peer: String, display: String) throws {
    guard UUID(uuidString: e.group) != nil, e.group == e.group.lowercased() else { return }
    let fields = e.foundation
    if e.type == "mlsInvite", groups[e.group] == nil {
      guard let name = fields.name, (1...64).contains(name.utf16.count),
        let route = fields.route, let owner = fields.card, let direct = fields.direct,
        pins?[peer] == nil || pins?[peer] == owner.listing.person,
        !groups.values.contains(where: { $0.mls?.route == route })
      else { return }
      _ = try owner.verify()
      let profile = try identity(display)
      let transport = try MLSDelivery(
        profile: profile, ownerCard: owner, direct: direct, route: route)
      var g = AppleGroup(
        id: e.group, name: name, owner: peer, me: profile.card.listing.person, mls: transport)
      g.members = [.init(id: owner.listing.person, name: owner.name, active: true)]
      groups[e.group] = g
      if pins == nil { pins = [:] }
      pins?[peer] = owner.listing.person
      return
    }
    guard var g = groups[e.group], var m = g.mls, !g.closed else { return }
    if g.owner == peer {
      if e.type == "mlsClose" {
        g.closed = true
        m.pending = []
        m.checkpoint = nil
        m.upload = nil
      } else if e.type == "mlsRoster", m.checkpoint != nil {
        guard let list = fields.roster, (2...(m.direct ? 2 : 21)).contains(list.count),
          try list[0].verify() == m.owner,
          list.contains(where: { $0.listing.person == m.card.listing.person })
        else { return }
        for item in list { _ = try item.verify() }
        m.roster = list
        m.confirmed = true
        g.members = list.map { .init(id: $0.listing.person, name: $0.name, active: true) }
      }
      g.mls = m
    } else if g.owner == nil, let i = g.members.firstIndex(where: { $0.id == peer }) {
      if e.type == "mlsLeave" { g.expel(peer, display: display, notify: false) }
      if e.type == "mlsOffer", !g.members[i].active, let target = fields.target,
        let guest = fields.card, let wire = fields.wire,
        pins?[peer] == nil || pins?[peer] == guest.listing.person
      {
        try m.admit(guest, peer: peer, target: target, package: wire)
        if pins == nil { pins = [:] }
        pins?[peer] = guest.listing.person
        g.mls = m
        g.members[i].active = true
        g.announce()
      }
    }
    groups[e.group] = g
  }
}
