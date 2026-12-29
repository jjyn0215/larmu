# Kotlin 서버 시험 범위표 (G7, 계획서 4.2 1)

`server/src/test/kotlin/app/larmu/server/*Test.kt`의 `@Test` 하나마다 한 줄이다. 그 시험이 보는 동작을 무엇이 Go
서버에서 보는지 적는다.

- `s:<이름>`: 비교 시나리오(`TestParity`). 이름 뒤에 `/`로 나뉜 묶음(`zone-known/…`)은 앞부분만 적어도 된다.
- `go:<이름>`: server-go의 Go 시험 함수.
- `g7:<이름>`: G7 2단계 뒷부분(2b)에 넣을 시나리오. 2b가 끝나면 남지 않는다.
- `na`: Go 서버에 해당하지 않음. 까닭을 비고에 적는다.

`coverage_test.go`(`TestCoverageTable`)가 Kotlin 시험 목록과 이 표가 한 줄씩 맞는지, 적은 시나리오와 시험이 있는지 본다.

| Kotlin 시험 | 비교 시나리오·Go 시험 | 비고 |
|---|---|---|
| `AccountDeviceTest.enrollNeedsGoogleButNoAgeCheck` | s:enroll s:devices s:enroll-age | |
| `AccountDeviceTest.deviceLoginIsIdempotentPerInstallationWithNewEpochs` | s:devices s:device-gaps | |
| `AccountDeviceTest.threeAlarmDevicesThen422EvenUnderConcurrency` | s:devices g7:race-device-limit | 동시 로그인은 G7 `race-*`(불변식만 판정) |
| `AccountDeviceTest.reinstalledAppTakesItsDeviceOver` | s:devices s:device-install-keys | |
| `AccountDeviceTest.reloginWithoutAlarmEnabledKeepsTheStoredReceiving` | s:device-relogin | |
| `AccountDeviceTest.onlySwitchingOnCountsAgainstTheDeviceLimit` | s:devices s:device-relogin | |
| `AccountDeviceTest.pushTokenMovesBetweenAccountsAndIsNeverReturned` | s:device-edits s:device-relogin | |
| `AccountDeviceTest.logoutAndRevokeAllInvalidateSessions` | s:revoke s:housekeeping-journal | |
| `AccountDeviceTest.webSessionNeedsCsrfAndOriginAndCannotReceiveAlarms` | s:web s:device-edits s:web-guards | |
| `AccountDeviceTest.reauthWindowGuardsRightsEndpoints` | s:reauth s:rights-export | |
| `AccountDeviceTest.preferencesUseRevisionAndIdempotencyKeys` | s:profile-edits | |
| `ActionFanOutTest.groupDismissReachesOnlyConsentingParticipants` | s:group-actions s:push-group | |
| `ActionFanOutTest.webGroupAndNonAndroidSessionsCannotAct` | s:actions s:web-guards s:web-contract | |
| `ActionFanOutTest.remoteSnoozeNeedsFreshRingingAndRespectsCooldownAndCaps` | s:group-actions s:actions go:TestOwnSnoozeTakesRemoteCountFromGate go:TestFixtureConformance s:remote-snooze-caps | 캡·쿨다운 판정은 G2 도메인 fixture(consent) |
| `ActionFanOutTest.concurrentOwnSnoozesAcceptExactlyOne` | s:actions g7:race-own-snooze | |
| `ActionFanOutTest.ownSnoozeLengthIsAStepNotTheSetLength` | s:actions s:remote-snooze-caps | |
| `ActionFanOutTest.concurrentRemoteSnoozesNeverExceedCaps` | g7:race-remote-snooze | |
| `ActionFanOutTest.lateGroupActionAndRevocationAndIdempotency` | s:group-actions s:group-action-late | |
| `ActionFanOutTest.revocationCancelsPendingEffectsAndBlocksNewOnes` | s:push-group s:sync-membership s:sync-gaps | |
| `ActionFanOutTest.personalAlarmIsSelfOnlyAndStartedOccurrenceCanBeClosedAfterOptOut` | s:actions s:group-actions s:remote-snooze-caps | |
| `ActionFanOutTest.sharingFiltersGroupOccurrencesAndRevocationHidesPast` | s:group-occurrences s:history-gaps | |
| `AuthorizationMatrixTest.everyRouteEveryRole` | g7:authorization-matrix | |
| `BoundaryTest.sharedDomainRunsOnServerJvm` | go:TestFixtureConformance | Go 도메인은 따로 구현하고 공통 fixture로 판정(ADR 0031) |
| `BoundaryTest.serverAuthorityUsesSharedDecisions` | go:TestFixtureConformance | |
| `BoundaryTest.runtimeClasspathHasNoTestOrClientModules` | go:TestNoTestHooksInProductionBuild | |
| `BoundaryTest.clientOnlyLibrariesAreNotOnServerClasspath` | na | Gradle classpath 경계. Go는 모듈 하나이고 클라이언트 라이브러리가 없다(go.mod) |
| `BoundaryTest.installDistLibIsTheRuntimeClasspath` | na | Gradle installDist 경계. Go는 정적 바이너리 하나(이미지 잡의 스모크가 그 바이너리를 띄움) |
| `ClientAddressTest.cfConnectingIpReachingTheServerIsNotTheClient` | go:TestClientAddress s:rate-limit s:client-address | |
| `ClientAddressTest.eachAddressCaddyHandsOverIsItsOwnBucket` | go:TestClientAddress s:rate-limit s:pairing-limits s:client-address | |
| `ClientGoneTest.aClientThatLeavesAStreamIsDebug` | go:TestClientGoneIsNotAnswered | 로그 수준은 알려진 차이 21 |
| `ClientGoneTest.aServerSideFailureStaysErrorWhateverItSays` | go:TestErrorKeepsTypesNotMessages go:TestPanicKeepsLocationsNotMessages | |
| `ClientGoneTest.clientWriterMarksOnlyItsOwnIoFailures` | go:TestClientGoneIsNotAnswered | |
| `DatabaseTest.migrationsApplyAndNotifyFiresOnlyAfterCommit` | go:TestCheckSchemaAfterFlywayMigrate go:TestListener | Go는 이행을 실행하지 않고 같은 SQL을 Flyway CLI가 적용(S3) |
| `DatabaseTest.v4UpgradesV3DataAndBackfillsOnlyWhatIsCertain` | na | 스키마 이행 SQL은 Kotlin 것 그대로(S3), Go는 실행하지 않는다. 운영 데이터의 이행 결과는 G8 리허설(4.2 2) |
| `DatabaseTest.v5UpgradesV4DataWithoutChangingRows` | na | 위와 같음 |
| `DatabaseTest.v6WidensRevokeReasonsAndKeepsRows` | na | 위와 같음 |
| `DatabaseTest.v7AddsOptedInAtAsNullForExistingParticipations` | na | 위와 같음 |
| `DatabaseTest.v12OnADatabaseAtV11GivesExistingParticipationsTheDefaultSound` | na | 위와 같음 |
| `DatabaseTest.v8KeepsAgeValuesAndAllowsNone` | na | 위와 같음 |
| `DatabaseTest.v9AddsPairingsAndKeepsSessions` | na | 위와 같음 |
| `DeliveryWorkerTest.currentRingingControlIsHighOtherStateNormal` | s:push-group s:push-delivery s:own-devices | |
| `DeliveryWorkerTest.notifyWakesWorkerAndPollingRecoversLostNotifications` | go:TestRunWakesAndPolls go:TestServeWorkerStreams | 깨우기와 polling은 프로세스 안의 시각이라 Go 시험 |
| `DeliveryWorkerTest.crashedClaimIsRecoveredAfterLeaseAndOwnersNeverOverlap` | s:push-leases go:TestLostLease go:TestConcurrentClaimsAreDisjoint | |
| `DeliveryWorkerTest.retryBackoffTerminalTokenAndReauthorization` | s:push-retries s:push-sessions go:TestBackoff s:push-group | |
| `DeliveryWorkerTest.oversizedPayloadDowngradesToFetchHint` | go:TestOversizeCommandBecomesHint go:TestFixtureConformance go:TestOversizedPayloadIsSentAsHint | 크기 경계는 G2 protocol fixture(sizeBoundary·oversize) |
| `DeliveryWorkerTest.twentyMembersFiveDevicesEachGetOwnBoundedMessage` | g7:fanout-twenty | |
| `DesktopActorTest.desktopReportsAcksAndActsSelfAndGroup` | s:desktop-actor | |
| `DesktopActorTest.desktopRingingCountsAsEvidenceForARemoteSnooze` | s:desktop-actor | |
| `DesktopActorTest.desktopWithoutAlarmsAndIosAreStillRefused` | s:actions s:sync-acks s:desktop-actor | |
| `DesktopActorTest.aRemovedDesktopGetsTheDurableEventWithoutAPushRow` | s:device-removal s:desktop-actor | |
| `ExpectedUserTest.aRequestForAnotherAccountWritesNothingThere` | s:devices s:expected-user | |
| `FirebaseRuntimeTest.firebaseModeInitializesFromServiceAccountB64AndFile` | go:TestParseServiceAccount go:TestNewVerifierFirebase | |
| `FirebaseRuntimeTest.failedIdTokenVerificationIs401WithoutNetwork` | go:TestFirebaseRefusesBeforeFetching | |
| `FirebaseRuntimeTest.sdkTokenParseFailureOnUncheckedClaimIs401WithoutNetwork` | go:TestFirebaseRefusesBeforeFetching | |
| `FirebaseRuntimeTest.malformedClaimsAre401BeforeAnyHttpCall` | go:TestFirebaseRefusesBeforeFetching go:TestFirebaseTimeBoundaries | |
| `FirebaseRuntimeTest.publicKeyArrayIs503` | go:TestFirebaseKeyFetchFailures | |
| `FirebaseRuntimeTest.publicKeyMalformedJsonIs503` | go:TestFirebaseKeyFetchFailures | |
| `FirebaseRuntimeTest.publicKeyInvalidCertificateIs503` | go:TestFirebaseKeyFetchFailures | |
| `FirebaseRuntimeTest.publicKeyTimeoutIs503` | go:TestFirebaseNetworkFailures | |
| `FirebaseRuntimeTest.cryptoRuntimeFailureWithInvalidTokenCodeIs503` | go:TestFirebaseKeyFetchFailures go:TestFirebaseSignature | Java 암호 런타임의 예외 분류. Go는 키를 읽지 못하면 503, 서명이 틀리면 401 |
| `FirebaseRuntimeTest.cryptoCauseOverridesMisleadingInvalidArgumentCode` | go:TestFirebaseKeyFetchFailures | Java SDK 예외 원인 분류(위와 같음) |
| `FirebaseRuntimeTest.unexpectedAuthErrorCodeIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.unknownSdkExceptionIs503` | go:TestFirebaseKeyFetchFailures go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.cancellationIsNotConvertedToAnAuthFailure` | go:TestFirebaseCancelled | |
| `FirebaseRuntimeTest.tenantMismatchFromSdkIs401` | go:TestFirebaseRefusesBeforeFetching go:TestFirebaseVerifies | |
| `FirebaseRuntimeTest.signedTokenAndActiveUserSucceed` | go:TestFirebaseVerifies | |
| `FirebaseRuntimeTest.revokedUserIs401AfterSignatureVerification` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.disabledUserIs401AfterSignatureVerification` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.deletedUserIs401AfterSignatureVerification` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.explicitUserNotFoundIs401` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userNotFoundWith404Is401` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookup5xxIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookupPermissionFailureIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookupRateLimitIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookupNetworkFailureIs503` | go:TestFirebaseNetworkFailures | |
| `FirebaseRuntimeTest.userLookupTimeoutIs503` | go:TestFirebaseNetworkFailures | |
| `FirebaseRuntimeTest.userLookupMalformedResponseIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookupUnknownErrorCodeIs503` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.userLookup5xxOverridesMisleadingUserNotFoundCode` | go:TestFirebaseAccountLookup | |
| `FirebaseRuntimeTest.forgedSignatureIs401AndDoesNotLookUpUser` | go:TestFirebaseSignature | |
| `FirebaseRuntimeTest.truncatedSignatureIs401AfterKeyFetchWithoutUserLookup` | go:TestFirebaseSignature | |
| `FirebaseRuntimeTest.loginRoutesReturn401WithFirebaseVerifier` | go:TestFirebaseLoginRoutes | |
| `FirebaseRuntimeTest.fcmSendPathRunsOnRuntimeClasspath` | go:TestFCMClassify go:TestFCMWire s:push-fcm | |
| `FirebaseRuntimeTest.publicKeyFetchFailureIs503WhileTokenErrorsStay401` | go:TestFirebaseKeyFetchFailures go:TestFirebaseRefusesBeforeFetching | |
| `FirebaseRuntimeTest.loginRouteAnswers503WhenKeysAreUnreachable` | go:TestFirebaseLoginRoutes | |
| `FirebaseRuntimeTest.loginRoutesHideKeyParsingAndUserLookupFailures` | go:TestFirebaseLoginRoutes | |
| `FirebaseRuntimeTest.accountDeletionPathRunsOnRuntimeClasspath` | go:TestFirebaseAdminDeleteUser s:auth-deletion | |
| `GroupAlarmTest.invitesAreHmacStoredLimitedAndNeverGrantAdmin` | s:invites g7:race-invite s:groups-gaps | |
| `GroupAlarmTest.rolesOwnershipTransferLeaveAndRejoinEpochs` | s:members s:succession s:groups-gaps | |
| `GroupAlarmTest.groupMemberLimitAndGroupLimit` | s:groups s:members s:groups-gaps | |
| `GroupAlarmTest.alarmCasVersionsAndPermissions` | s:alarms s:group-alarms | |
| `GroupAlarmTest.planProjectionUsesSharedIdsAndViewerFormat` | s:plans s:plan-labels | |
| `GroupAlarmTest.participationConsentCasAndFailSafeRevocation` | s:participation s:groups-gaps | |
| `GroupAlarmTest.importIsIdempotentAndKeepsLocalIds` | s:imports | |
| `GroupAlarmTest.personalAlarmLimit` | s:alarm-limits | |
| `GroupDeleteTest.ownerAloneDeletesTheGroupAndItsRows` | s:group-delete s:group-delete-gaps | |
| `GroupDeleteTest.ownerHandsOnInsteadOfArchiving` | s:group-delete s:succession s:group-delete-gaps | |
| `GroupDeleteTest.aRequestThatWaitedOnADeletedGroupIsNotFound` | g7:race-group-delete | |
| `GroupDeleteTest.theOwnersOtherPhoneIsToldWithoutAnyParticipation` | s:group-delete s:push-membership s:group-delete-gaps | |
| `GroupDeleteTest.theDeletionLeavesNoRowOfTheGroupAndTouchesNoOther` | s:group-delete s:group-delete-gaps | 모든 표의 행을 비교 시험이 대조 |
| `GroupDeleteTest.aRestoreDeletesTheGroupAgainOnce` | s:ops-reapply s:ops-reapply-restore | |
| `HealthTest.healthIsAvailable` | go:TestHealth go:TestReady | |
| `LabelsTest.koreanAndEnglishAreAsBefore` | go:TestGolden s:plan-labels go:TestKotlinLabelsTest | |
| `LabelsTest.otherLanguagesPlaceTheDayPeriodTheirWay` | go:TestGolden s:plan-labels go:TestKotlinLabelsTest | |
| `LabelsTest.wordsInTheUiLanguageFormatsInTheFormatLocalesRegion` | go:TestGolden s:plan-labels go:TestKotlinLabelsTest | |
| `LabelsTest.anUnsupportedLocaleStillLabelsAndABadTagIsRefused` | go:TestGolden go:TestForLanguageTag s:plan-labels s:locales go:TestKotlinLabelsTest go:TestValidLocale | |
| `MaintenanceCommandTest.unsealReceiptsOpensTheDatabaseAsItIsWithoutMigratingOrFirebase` | go:TestMaintenanceCommands s:ops-unseal-receipts | |
| `MaintenanceCommandTest.reapplyRevocationsMigratesToThisImageButNeedsNoFirebase` | go:TestMaintenanceCommands s:ops-reapply-owners | Go는 migrate 대신 스키마 확인(알려진 차이 27, 사용자 결정 2026-12-29) |
| `MaintenanceCommandTest.startSyncGenerationNeedsAfterRestore` | s:ops-sync-generation go:TestParseMaintenance | |
| `MaintenanceCommandTest.startSyncGenerationRefusesExtraOrUnknownArguments` | s:ops-sync-generation go:TestParseMaintenance | |
| `MaintenanceCommandTest.startSyncGenerationRollsBackWhenTheJournalDirectoryCannotBeWritten` | go:TestGenerationRollsBackWhenTheJournalCannotBeWritten | |
| `MaintenanceCommandTest.anythingElseStartsTheService` | go:TestUnknownCommandDoesNotServe | 차이 27: Go는 모르는 하위 명령을 거부(2) |
| `OwnDevicesStopTest.aDismissOnOneOfMyPhonesIsPushedToTheOtherAtOnce` | s:own-devices | |
| `OwnDevicesStopTest.aPhoneThatReportedItRingsGetsTheHighStop` | s:own-devices | |
| `PairingTest.pcSignsInThroughThePhone` | s:pairing-desktop | |
| `PairingTest.aQrAloneGivesNothing` | s:pairing-desktop s:pairing-gaps | |
| `PairingTest.approversAreAndroidSessionsOnly` | s:pairing-desktop s:pairing-rejections s:pairing-gaps | |
| `PairingTest.aWrongCodeEndsThePairing` | s:pairing-rejections | |
| `PairingTest.twoMinutesThenGone` | s:pairing-polls | |
| `PairingTest.cancelledByEitherSide` | s:pairing-rejections | |
| `PairingTest.thePlanLimitAndSigningInWithoutAlarms` | s:pairing-approval-checks | |
| `PairingTest.aSlotTakenAfterTheApprovalSignsInWithoutAlarms` | s:pairing-approval-checks | |
| `PairingTest.theSamePcPairedAgainIsTheSameDevice` | s:pairing-approval-checks s:pairing-again | |
| `PairingTest.theApprovalNeedsTheApprovingSessionAlive` | s:pairing-approval-checks | |
| `PairingTest.concurrentCompletionsSignInOnce` | g7:race-pairing-complete | |
| `PairingTest.requestLimits` | s:pairing-limits s:pairing-limit-gaps | |
| `PairingTest.pcCallsWithoutASessionAreLimitedPerNetwork` | s:pairing-limits s:pairing-limit-gaps | |
| `PairingTest.onePairingCannotHoldTheWaits` | s:pairing-polls go:TestPairingWaits go:TestPairingEndedPollAnswersAtOnce | |
| `PairingTest.limiterKeysArePruned` | go:TestPruneKeepsLongestWindow go:TestServeHousekeeping | 메모리 속도 제한 키 정리는 프로세스 안이라 비교 대상 아님 |
| `PairingTest.networkComparison` | go:TestNetworkOf s:pairing-gaps | |
| `PairingTest.desktopSessionRefresh` | s:refresh s:refresh-gaps | |
| `PairingTest.aRefreshedTokensStreamEndsWithoutSessionRevoked` | s:events-sessions | |
| `PairingTest.aRefreshReplayIsBoundToItsSession` | s:refresh s:refresh-bound | |
| `PairingTest.refreshIsLimitedPerDevice` | s:refresh-limit | |
| `ReceiptSecretsTest.inviteReceiptKeepsNoTokenAndReplaysTheSameLink` | s:sealed-receipts s:rollback-gate | |
| `ReceiptSecretsTest.deletionReceiptKeepsNoStatusToken` | s:rights-deletion | |
| `ReceiptSecretsTest.legacyClearReceiptIsSealedOnceByHousekeepingAndStillReplays` | s:housekeeping-legacy-receipts | |
| `ReceiptSecretsTest.sealedBodyMovedToAnotherKeyOrUserIsNotReplayed` | s:sealed-receipts go:TestReceiptSeal | |
| `ReceiptSecretsTest.anotherMasterKeyCannotOpenTheReceipt` | s:sealed-receipts s:ops-unseal-receipts go:TestReceiptSeal | |
| `ReceiptSecretsTest.unsealForRollbackRestoresTheClearBody` | s:ops-unseal-receipts | |
| `ReceiptSecretsTest.exportReceiptHasNoSecretToSeal` | s:rights-export | |
| `ReceiptSecretsTest.needsSealFindsSecretMembersOnly` | s:receipt-seal-rule go:TestReceiptSeal | 두 서버의 봉인 판정을 같은 본문들로 대조 |
| `ReceiptSecretsTest.secretLikeProtocolFieldsAreSealedOrAllowed` | go:TestSecretLikeFieldsAreSealedOrAllowed go:TestSecretLikeScan | |
| `RetentionTest.exportedJournalFilesGoAfterNinetyDays` | s:housekeeping-journal go:TestPruneJournal | |
| `RetentionTest.pruningLeavesLinksAndDirectoriesAlone` | s:housekeeping-journal go:TestPruneJournal | |
| `RetentionTest.aBrowserGoesThirtyDaysAfterItsSignInEnded` | s:housekeeping-sessions s:housekeeping-browsers | |
| `RetentionTest.requestRecordsGoAfterTheirPeriod` | s:housekeeping-records | |
| `RetentionTest.aLoggedFailureCarriesNoMessage` | go:TestErrorKeepsTypesNotMessages go:TestPanicKeepsLocationsNotMessages | |
| `ReviewFixesTest.c1MembershipReapplyNeverReusesEpochs` | s:ops-reapply s:ops-reapply-periods | 기기 쪽 EnvelopeValidator 판정은 서버 밖 |
| `ReviewFixesTest.c1MembershipReapplyRecreatesMissingRow` | s:ops-reapply s:ops-reapply-periods | |
| `ReviewFixesTest.c1MembershipReapplyKeepsALaterPeriod` | s:ops-reapply s:ops-reapply-periods | |
| `ReviewFixesTest.c1ConsentReapplyUpsertsMissingRowAndRespectsLaterGrant` | s:ops-reapply s:ops-reapply-periods | |
| `ReviewFixesTest.c1DeviceReapplyKeepsALaterLogin` | s:ops-reapply s:ops-reapply-periods | |
| `ReviewFixesTest.m1ForwardedForSpoofingDoesNotBypassRateLimits` | s:rate-limit-forwarded go:TestClientAddress | |
| `ReviewFixesTest.m1WebSessionAndCookieWritesRequireOrigin` | s:web s:web-guards | |
| `ReviewFixesTest.m2ReauthWindowIsMeasuredFromAuthTime` | s:reauth go:TestFirebaseVerifies go:TestDevInsecure s:account-gaps | |
| `ReviewFixesTest.m3DeadWebSessionsAreNotListed` | s:ringer s:web-session-limit | |
| `ReviewFixesTest.m4BindingChangesAreDeviceScopedAndMonotonic` | s:bindings s:binding-sync | |
| `ReviewFixesTest.m5SseFollowsMembershipAndSessionOnEveryWake` | s:events-stream s:events-sessions s:events-group-hints | |
| `ReviewFixesTest.m6DeletionPurgesOnlyAfterSessionRevokedIsDeliveredOrGraceExpires` | s:rights-deletion go:TestProcessDeletions | |
| `ReviewFixesTest.m3HistoryMasksGroupTitlesAfterLeaving` | s:group-actions s:groups-gaps | |
| `ReviewFixesTest.m4EffectRevokedRevisionIsMonotonic` | s:sync-membership s:group-actions | |
| `ReviewFixesTest.m5OptInChangeNotifiesTheGroup` | s:events-group-hints | |
| `RightsTest.exportContainsOnlyOwnDataAndExpires` | s:rights-export s:housekeeping-records | |
| `RightsTest.deletionRevokesImmediatelyHandsOverAndPurges` | s:rights-deletion s:auth-deletion s:rights-gaps | |
| `RightsTest.revocationJournalIsExportedAndReappliedAfterRestore` | s:ops-reapply-restore s:housekeeping-journal | |
| `RightsTest.auditRowsHoldNoRawIdentifiers` | s:rights-deletion s:enroll | 감사 행은 비교 시험이 모든 시나리오에서 대조(참조는 HMAC를 다시 계산해 이름으로) |
| `RightsTest.ageFieldsInDataAndExportAndAfterDeletion` | s:enroll s:rights-export s:rights-deletion s:enroll-age | |
| `RingingReportTest.theHeartbeatKeepsTheOtherPhoneOnTheHighStop` | s:own-devices | |
| `RingingReportTest.withoutTheHeartbeatTheStartAloneGoesStale` | s:own-devices | |
| `RingingReportTest.aStopReportEndsItAndALateBeatDoesNotRingAgain` | s:sync-executions s:own-devices | |
| `RingingReportTest.aGroupDismissIsHighOnlyToTheMembersDeviceThatRings` | s:push-group s:own-devices | |
| `RingingReportTest.theRingingAnswerSaysWhetherAGroupActionWouldReachAnyone` | s:sync-executions | |
| `RingingReportTest.onlyAMemberWhoMaySendItLearnsAnything` | s:sync-executions s:sync-acks | |
| `RingingReportTest.aGroupSnoozeTakesTheHeartbeatAsItsEvidence` | s:group-actions s:own-devices | |
| `RingingReportTest.withoutTheHeartbeatAGroupSnoozeFindsNoRing` | s:group-actions s:own-devices | |
| `RingingReportTest.noReachOutsideTheOccurrencesOpenWindow` | s:sync-executions | |
| `RingingReportTest.noReachForAParticipationOfAnEarlierMembership` | s:sync-executions s:sync-membership s:sync-gaps | |
| `RingingReportTest.reachAnswersAreLimitedPerMinute` | s:sync-executions | |
| `S1aReviewTest.g1AppliedBelongsToTheSessionThatReportedIt` | s:apply-state-gaps s:sync-acks s:sync-gaps | |
| `S1aReviewTest.g1AppliedSurvivesSyncLogRetention` | s:housekeeping-records | |
| `S1aReviewTest.successionPreviewIsOwnerOnlyRateLimitedAndNeverExported` | s:succession s:rights-export s:groups-gaps | |
| `S1aReviewTest.successionPreviewIsStableForADayUnlessMembershipChanges` | s:succession | |
| `S1aReviewTest.deletionAndInviteAcceptTakeTheGroupBeforeTheUser` | g7:race-succession | 잠금 순서 자체는 `TestJavaUUIDCompare`와 서비스 코드(그룹 → 멤버십 → 사용자) |
| `S1aReviewTest.ownerLeavingWhileSuccessorDeletesOrAJoinerAccepts` | g7:race-succession | |
| `S1aReviewTest.restoreReappliesTheChosenSuccessorOrFallsBack` | s:ops-reapply go:TestDecodeOwnerChoice go:TestMaintenanceCommands | |
| `S1aReviewTest.optingOutRevokesRemoteConsentSoItNeverComesBack` | s:participation s:group-alarms s:participation-gaps | |
| `S1aTest.g1ApplyStatePerOwnDevice` | s:apply-states s:apply-state-gaps s:alarm-list | |
| `S1aTest.g2ConflictBodiesCarryTheLatestState` | s:alarms s:participation s:group-alarms | 409 본문(`currentRevision`·`latestAlarm`·`participation`)은 비교 시험이 글자까지 대조 |
| `S1aTest.reconsentRuleMatchesServerRevisions` | s:participation s:bindings | |
| `S1aTest.g4DisablingAnotherDeviceHintsThatDeviceFirst` | s:push-delivery s:device-edits | |
| `S1aTest.g5d4GroupStatusShowsSharedRowsOnlyWithPublicTime` | s:group-occurrences | |
| `S1aTest.g6ExportDownloadWindowIsFifteenMinutes` | s:rights-export s:rights-export-failed | |
| `S1aTest.g8InviteListForManagersWithoutTokens` | s:invites | |
| `S1aTest.d1OwnerLeavingHandsOverByRule` | s:succession s:members | |
| `S1aTest.d1DirectTransferChosenSuccessorAndArchive` | s:members s:succession s:group-delete s:group-delete-gaps | |
| `S1aTest.d1ConcurrentLeavesAndTransfersKeepOneOwner` | g7:race-succession | |
| `S1aTest.d1DeletionUsesChosenSuccessorsAndFallsBack` | s:rights-deletion s:rights-gaps | |
| `S1aTest.d9WebMayRevokeButNeverGrantOrWiden` | s:participation s:group-alarms | |
| `S1aTest.g10GroupAndDeviceChangesWakeStreams` | s:events-stream go:TestListener s:events-hints | |
| `S1aTest.g10SseSendsUserDevicesHint` | s:events-notify-loss s:events-sessions | |
| `S1bTest.g3DeviceNameIsStoredAndShownOnOwnDeviceViews` | s:devices s:device-edits s:alarm-list s:device-gaps | |
| `S1bTest.d2GroupColorIsStoredForEveryMember` | s:groups s:sync-snapshot | |
| `S1bTest.d5LatestWriterIsNamedInLiveViewsOnly` | s:group-alarms s:latest-writer | |
| `S1bTest.g9bNewOwnerSeesWhyAndFromWhom` | s:succession s:rights-export s:rights-deletion s:rights-gaps | |
| `S1bTest.g11PlanListsEveryReadableAlarmWithOwnOptIn` | s:plans s:group-plans s:plan-gaps | |
| `S1bTest.g12ResyncHintsOnlyThatDeviceAndIsLimited` | s:resync s:device-gaps | |
| `S1bTest.g13HistoryNamesTheSenderOnlyWhileShared` | s:group-actions s:history-gaps | |
| `S1bTest.g9bRestoreReapplicationKeepsTheReason` | s:ops-reapply s:ops-reapply-restore s:ops-reapply-owners | |
| `S1bTest.g13SenderWhoLeavesOrDeletesIsNotNamed` | s:group-actions s:rights-deletion s:history-gaps | |
| `S1bTest.g11PlanAcceptsExactlyThirtyOneDays` | s:plans | |
| `S1bTest.g11PlanFollowsDstTransitionsInAlarmZone` | s:plan-dst go:TestFixtureConformance | |
| `S1bTest.g11WorstCasePlanIsCompleteAndMeasured` | s:plan-caps | |
| `S1cTest.ringPlanOnlyOptedInWithOwnState` | s:ring-plan s:ring-plan-states | |
| `S1cTest.ringPlanWindowFollowsDstAndBounds` | s:ring-plan s:plan-dst | |
| `S1cTest.ringPlanUserIdAndRemoteStopped` | s:group-actions s:ring-plan-states s:ring-plan-stops | |
| `S1cTest.ringPlanPagesOnAtOnceWhenPastOccurrencesFillTheCap` | s:plan-caps | |
| `S1cTest.groupSnoozePastItsTtlIsNotShownToTheWeb` | s:group-actions | |
| `S1cTest.webSelfActionAllowedGroupForbidden` | s:actions s:web-guards | |
| `S1cTest.webSecondActionWithStaleBaseIsRefused` | s:actions s:web-guards | |
| `S1cTest.webSelfActionOnGroupAlarmStaysSelf` | s:actions s:group-actions s:web-guards | |
| `S1cTest.webActionNeedsOriginAndNeverLeaksAcrossUsers` | s:actions s:web-actions-users | |
| `S1cTest.webAcksStillForbidden` | s:sync-acks s:actions | |
| `S1cTest.phoneSelfAndGroupEffectsReachTheWebSessionLog` | s:web-log | |
| `S1cTest.capKeepsWholeInstantsAndMovesTheEndBack` | go:TestCapByInstant | |
| `S1cTest.planAndRingPlanWorstCaseAreCappedAndMeasured` | s:plan-caps | |
| `S1d5Test.fidsGoToFidAndOlderRegistrationTokensToToken` | go:TestIsFID s:push-fcm | |
| `S1d5Test.everyExplicitEndOfANativeSessionSaysWhy` | s:revoke s:device-removal s:push-sessions s:device-gaps s:web-guards | |
| `S1d5Test.accountDeletionEndsTheOtherDevicesWithItsReason` | s:rights-deletion | |
| `S1d5Test.aReappliedAccountDeletionSaysAccountDeleted` | s:ops-reapply s:ops-reapply-owners | |
| `S1d5Test.anEndedSessionsAddressCarriesOnlyItsSessionRevoked` | s:push-sessions s:push-address-gaps | |
| `S1d5Test.theNextAccountOnTheInstallationTakesTheAddress` | s:device-relogin s:push-address-gaps | |
| `S1d5Test.aReloginKeepsItsAddressWhatTheOldRevocationPushComesTo` | s:push-sessions s:push-address-gaps | |
| `S1d6Test.cursorsFromBeforeARestoreAreToldToTakeASnapshot` | s:ops-sync-generation s:ops-sync-generation-reads | |
| `S1d6Test.aRestoreBeforeAnEarlierRestoreStillStartsAHigherGeneration` | s:ops-sync-generation | |
| `S1d6Test.anOrdinaryLogFloorIsNotARestore` | s:housekeeping-records s:sync-snapshot s:sync-pages | |
| `S1d8Test.thePreviewCountsTheGroupsLiveAlarmsOnly` | s:invite-preview | |
| `S1d8Test.theOrbIsTheStoredColourOrTheGroupIdsWithoutTheId` | s:invite-preview go:TestOrbIndexMatchesTheContractExamples | ID에서 정하는 색은 그룹 ID가 실행마다 달라 비교 시험에 기록하지 않고 Go 시험(계약 예시)이 맡음 |
| `S1d8Test.theOrbRuleMatchesTheContractExamples` | go:TestOrbIndexMatchesTheContractExamples | |
| `S1d8Test.theBodySaysNothingAboutTheAlarmsOrTheGroupsId` | s:invites s:invite-preview | |
| `S1d8Test.anEndedInviteStillAnswersAsItDid` | s:invites | |
| `S1d8Test.successfulPreviewsAreLimitedPerAccountAndInvite` | s:invites s:invite-preview | |
| `S1d9Test.anOccurrencePlannedBeforeTheImportIsNotTheAccountsToRing` | s:ring-plan s:ring-plan-states s:ring-bounds | |
| `S1d9Test.anOccurrenceADeviceReportedStaysWhatItReported` | s:ring-plan-states s:ring-bounds | |
| `S1d9Test.anImportBeforeThePlannedTimeRingsAsAlways` | s:ring-bounds | |
| `S1d9Test.aCreatedAlarmSendsNoBound` | s:alarms s:sync-snapshot s:ring-bounds | |
| `S1d9Test.aBrowserThatStartsRingingAfterThePlannedTimeDoesNotRingIt` | s:ring-plan s:ring-plan-states | |
| `S1d9Test.aRegisteredTabThatSleptStillRingsLate` | s:ring-bounds | |
| `S1d9Test.turningRingingOffAndOnStartsFromThen` | s:ring-bounds | |
| `S1d9Test.aMemberWhoOptsInAfterThePlannedTimeIsNotRungForIt` | s:ring-bounds | |
| `S1d9Test.optingOutAndInAgainStartsFromTheNewOptIn` | s:ring-bounds | |
| `S1d9Test.aParticipationFromBeforeTheTimeWasKeptHasNoBound` | s:ring-bounds | opted_in_at이 없는 옛 행은 시험이 DB에 씀 |
| `S1d9Test.anEditAfterTheImportKeepsTheBound` | s:ring-bounds | |
| `S1d9Test.leftOutOccurrencesTakeNoPlaceInTheCap` | s:plan-caps s:ring-bounds | |
| `S1d9Test.aFanOutRowIsNotARecord` | s:ring-bounds | |
| `S1d9Test.aRevokeAndABindingKeepTheOptInTime` | s:ring-bounds | |
| `S1dTest.freeAccountReceivesOnThreeDevices` | s:devices s:device-edits | |
| `S1dTest.aLowerLimitKeepsReceivingDevicesAndRefusesNewOnes` | s:device-limit-lowered | |
| `S1dTest.aNewWebSignInReplacesTheOldSessionAndItsRinging` | s:web s:web-replace | |
| `S1dTest.webSignInNamesTheBrowserRow` | s:web-names s:web-contract | 시험 전용 플랜 표 대신 실제 FREE(브라우저 1개) |
| `S1dTest.deviceNamesRefuseInvisibleAndBidiCharacters` | s:device-names go:TestNames | 짝 없는 서로게이트는 알려진 차이 14라 비교에서 뺌 |
| `S1dTest.concurrentWebSignInsLeaveExactlyOneLiveSession` | g7:race-web-sign-in | |
| `S1dTest.concurrentRingerRequestsKeepThePlanCap` | g7:race-ringer | PAID 브라우저 3개를 FREE(울림 1)로 내린 뒤 동시 요청 |
| `S1dTest.theThirdWebSessionRevokesTheOldest` | s:web-session-limit | 실제 PAID(브라우저 3개)에서 네 번째 |
| `S1dTest.oneRingingBrowserAtATimeAndSwitching` | s:ringer s:web-guards s:ring-plan | |
| `S1dTest.ringingEndsWithTheSession` | s:ringer s:web-session-limit s:housekeeping-sessions | |
| `S1dTest.planChangeChangesTheWebLimits` | s:web-session-limit s:ringer | |
| `S1dTest.groupAndAlarmLimitsComeFromThePlan` | s:groups s:invites s:alarm-limits s:group-alarms | 실제 표의 그룹 한도는 FREE와 PAID가 같아, Owner 플랜을 따르는지는 드러나지 않음 |
| `S1dTest.aReplacedBrowsersStreamEndsWithTheReason` | s:events-sessions s:web-replace | |
| `SharedConformanceTest.everySharedFixturePassesOnServerClasspath` | go:TestFixtureConformance | |
| `SoundTest.personalSoundDefaultsSetsKeepsAndRefusesUnknown` | s:participation s:sound-gaps | |
| `SoundTest.anImportKeepsTheChoicesMadeBeforeSignIn` | s:imports | |
| `SoundTest.sameSoundAgainIsNoChange` | s:participation s:sound-gaps | |
| `SoundTest.groupMembersChooseTheirOwnAndTheBrowserGetsMine` | s:group-alarms s:ring-bounds | |
| `SyncTest.eachRecipientGetsOwnProjectionWithCursorPaging` | s:sync-pages s:sync-membership | |
| `SyncTest.oldMembershipEventsAreHiddenExceptTheClosingOne` | s:sync-membership | |
| `SyncTest.cursorBeyondRetentionNeedsFullSyncAndSnapshotIsConsistent` | s:sync-snapshot s:housekeeping-records s:sync-gaps | |
| `SyncTest.sseReplaysFromLastEventIdAndStreamsNewEventsViaNotify` | s:events-stream s:events-notify-loss | |
| `SyncTest.sseRequiresSessionAndRejectsStaleCursor` | s:events-stream s:events-limit | |
| `WebContractTest.routeAnswersForTheWeb` | s:web-contract go:TestContractGoldensAreWebContractTests | |
| `WebPairingTest.aBrowserSignsInThroughThePhone` | s:pairing-web | |
| `WebPairingTest.aQrSignInKeepsThePlansWebSignIns` | s:pairing-web-sessions | |
| `WebPairingTest.theAlarmDeviceLimitDoesNotApply` | s:pairing-web-sessions | |
| `WebPairingTest.requestsAndLimits` | s:pairing-web s:pairing-limits | |
