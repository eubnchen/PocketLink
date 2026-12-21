import PocketLinkCore
import Testing

struct SessionRecoveryTests {
    @Test func backoffStopsAndShortSuccessDoesNotRestartIt() {
        var retry = RetryBudget()
        var waits: [Int] = []
        for i in 0..<10 {
            if let delay = retry.next() { waits.append(delay) }
            retry.observe(healthy: true, at: Double(i * 30))
            retry.observe(healthy: true, at: Double(i * 30 + 19))
        }
        #expect(waits == [1, 2, 4, 8, 15])
        retry.observe(healthy: false, at: 300)
        retry.observe(healthy: true, at: 301)
        retry.observe(healthy: true, at: 321)
        let renewed = retry.next()
        #expect(renewed == 1)
    }

    @Test func transientDisconnectGetsOneFixedGracePeriod() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        health.interrupt(at: 2)
        health.interrupt(at: 5)
        let early = health.tick(at: 6.9, awaitingVideo: true, mayReduce: true)
        health.replied(at: 6.95)
        let expired = health.tick(at: 7, awaitingVideo: false, mayReduce: false)
        #expect(early == .none && expired == .retry)
        health.authenticated(at: 8)
        let restored = health.tick(at: 9, awaitingVideo: false, mayReduce: true)
        #expect(restored == .none && !health.interrupted)
    }

    @Test func waitingForHostIsDifferentFromStuckHandshake() {
        var health = SessionHealth()
        health.negotiating(at: 0)
        let stuck = health.tick(at: 30, awaitingVideo: false, mayReduce: false)
        #expect(stuck == .retry)
        health.waitingForHost()
        let offline = health.tick(at: 3600, awaitingVideo: false, mayReduce: false)
        #expect(offline == .none)
        health.negotiating(at: 3601)
        health.authenticated(at: 3602)
        let noReply = health.tick(at: 3614, awaitingVideo: false, mayReduce: false)
        #expect(noReply == .retry)
    }

    @Test func stillFramesProtectedAppsAndSleepDoNotCauseEncoderRestarts() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        for time in 0...3600 {
            let t = Double(time)
            if time.isMultiple(of: 3) { health.replied(at: t) }
            let result = health.tick(at: t, awaitingVideo: false, mayReduce: true)
            #expect(result == .none)
        }
    }

    @Test func missingVideoGetsOneKeyframeRequestAndBoundedFallback() {
        for adaptive in [false, true] {
            var health = SessionHealth()
            health.authenticated(at: 0)
            var actions: [SessionHealth.Action] = []
            var times: [Int] = []
            for time in 0...23 {
                health.replied(at: Double(time))
                let action = health.tick(at: Double(time), awaitingVideo: true, mayReduce: adaptive)
                if action != .none { actions.append(action); times.append(time) }
                if action == .pictureUnavailable { break }
            }
            #expect(times == [3, 8, 11, 23])
            let repair: SessionHealth.Action = adaptive ? .reduceQuality : .restartPicture
            #expect(actions == [.requestPicture, repair, .requestPicture, .pictureUnavailable])
        }
    }

    @Test func aSlowHostIsNotCancelledDuringServerSetup() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        var times: [Int] = []
        for i in 0...180 {
            let t = Double(i)
            health.replied(at: t)
            let result = health.tick(at: t, awaitingVideo: true, mayReduce: true, startingEncoder: true)
            if result != .none { times.append(i) }
            #expect(result != .retry)
        }
        #expect(times == [32, 64])
        let lostControl = health.tick(at: 192, awaitingVideo: true, mayReduce: true, startingEncoder: true)
        #expect(lostControl == .retry)
    }

    @Test func explicitHostFailuresAndTimeoutsShareOneRepairBudget() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        let first = health.videoStopped(at: 1, mayReduce: false)
        let repeated = health.videoStopped(at: 2, mayReduce: true)
        let third = health.videoStopped(at: 3, mayReduce: true)
        #expect(first == .restartPicture && repeated == .pictureUnavailable && third == .none)
        health.resetPicture()
        let next = health.videoStopped(at: 5, mayReduce: true)
        #expect(next == .reduceQuality)
        health.interrupt(at: 6)
        let interrupted = health.videoStopped(at: 7, mayReduce: true)
        #expect(interrupted == .none)
    }

    @Test func lateEncoderReadyAllowsTimeForFirstFrameButCannotExtendIndefinitely() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        var times: [Int] = []
        for i in 0...22 {
            let t = Double(i)
            health.replied(at: t)
            let action = health.tick(at: t, awaitingVideo: true, mayReduce: false,
                                     startingEncoder: i < 14 || i.isMultiple(of: 2) && i > 14)
            if action != .none { times.append(i) }
        }
        #expect(times == [17, 22])
    }

    @Test func oneFrameThenAnotherEndDoesNotCreateARestartLoop() {
        var health = SessionHealth()
        health.authenticated(at: 0)
        let first = health.videoStopped(at: 1, mayReduce: true)
        health.pictureReceived(at: 2)
        let repeated = health.videoStopped(at: 2.1, mayReduce: true)
        #expect(first == .reduceQuality && repeated == .pictureUnavailable)
        health.resetPicture()
        let later = health.videoStopped(at: 10, mayReduce: true)
        #expect(later == .reduceQuality)
    }

    @Test func onlyKnownStartupStagesExtendTheVideoDeadline() {
        #expect(PictureStage(rawValue: "unknown") == nil)
        for stage in [PictureStage.preparing, .wireless, .shizuku, .encoder] {
            #expect(stage.isStarting && !stage.failure.isEmpty)
        }
        for stage in [PictureStage.waiting, .sending, .decoding] {
            #expect(!stage.isStarting && !stage.status.isEmpty)
        }
    }

    @Test func candidatesStayInOrderAndAreDeliveredOnce() {
        var early = EarlyCandidates<Int>()
        for i in 0..<200 {
            let deferred = early.accept(i)
            #expect(deferred == nil)
        }
        let delivered = early.activate()
        let duplicate = early.activate()
        let live = early.accept(200)
        #expect(delivered == Array(0..<128) && duplicate.isEmpty && live == 200)
    }

    @Test func routeComesFromBothEndsOfTheSelectedPair() {
        #expect(ConnectionPath(local: "host", remote: "srflx") == .direct)
        #expect(ConnectionPath(local: "relay", remote: "host") == .relay)
        #expect(ConnectionPath(local: "prflx", remote: "relay") == .relay)
        #expect(ConnectionPath(local: "srflx", remote: nil) == .unknown)
        #expect(ConnectionPath(local: nil, remote: nil) == .unknown)
    }

    @Test func congestionNeedsThreeSamplesAndRecoveryRespectsCeiling() {
        var quality = AdaptiveQuality(ceiling: 2)
        var changes: [Int] = []
        for t in 0...150 {
            let rtt = t <= 6 ? 500 : 75
            if let level = quality.observe(rtt: rtt, dropped: 0, at: Double(t)) { changes.append(level) }
            if t == 5 { #expect(quality.level == 2) }
            if t == 50 { #expect(quality.level == 1) }
        }
        #expect(changes == [1, 2] && quality.level == quality.ceiling)
    }

    @Test func dropDeltasRespectCounterResetAndStartupCooldown() {
        var quality = AdaptiveQuality(ceiling: 3)
        for (idx, count) in [500, 0, 10, 25, 50].enumerated() {
            _ = quality.observe(rtt: 90, dropped: count, at: Double(idx * 3))
        }
        #expect(quality.level == 2)
        let low = quality.lowerForStartup(at: 15)
        #expect(low == 1)
        for t in stride(from: 18, through: 102, by: 3) {
            _ = quality.observe(rtt: 90, dropped: 0, at: Double(t))
        }
        #expect(quality.level == 1)
        _ = quality.observe(rtt: 90, dropped: 0, at: 105)
        #expect(quality.level == 2)
        for _ in 0..<10 { quality.lowerForStartup(at: 110) }
        #expect(quality.level == 0)
    }
}
