<!--
Privacy policy, English. An equal translation of privacy-ko.md (the original): same sections, ids, tables and order
(web/src/site/legal.test.ts). Published as /en/privacy (and linked from every other language). The legal basis of each clause is
in privacy-ko.md's footnotes. {EFFECTIVE_DATE} comes from docs/legal/effective.json ("privacy"); {OPERATOR_EMAIL} from
web/src/operator.json. Not reviewed by a lawyer (docs/legal/README.md).
-->
# Privacy Policy

Larmu (the “service”) is run by an individual developer (the “operator”). The operator follows the Personal Information Protection Act of the Republic of Korea and other applicable laws, and sets out this privacy policy to protect your personal information and to handle your concerns quickly. If the Korean original and this translation differ, the Korean original prevails. This policy covers the Larmu Android app, the PC app and the web (larmu.app).

### At a glance

- Alarms you use without signing in stay on your device and never reach the operator.
- When you sign in, we process the name and email of your Google account, the alarms and groups you make, and details of your devices.
- We never use personal information for ads, sale or profiling, and we never give it to third parties.
- Sign-in (Google sign-in and Firebase Authentication), app notifications (Google FCM) and connection delivery (Cloudflare) are handled by processors, which moves personal information outside Korea. The Google sign-in button on the public home page connects to Google when the page opens.
- Visits to the public web pages are counted without cookies.
- You can export your data and delete your account at any time in the app and on the web.

## 1. Why we process personal information {#purpose}

We process personal information only for these purposes. If a purpose changes, we tell you first and ask for any consent needed.

| Purpose | What it covers |
|---|---|
| Your account | Joining and signing in with Google, confirming it is you, deleting accounts, preventing misuse |
| Alarms | Keeping your alarms, setting the same alarms on all your devices (phone, PC, web browser), ringing them on time, applying dismiss and snooze |
| Groups | Making groups and inviting people, setting group alarms together and, if you turn them on, sharing responses and remote dismiss and snooze |
| Notifications | Telling your devices at once about alarm changes and remote actions |
| Support | Reading and answering your questions, keeping a record of them |
| Reliability and security | Finding faults, preventing abuse such as with request limits, security audits, backups and recovery |
| Visit counts | Counting visits to the public web pages (landing, terms, this policy, support) and how fast they load, without cookies |

We never use it for ads, selling personal information, profiling or analysing sleep habits. Alarm times and dismiss times can hint at daily routines, so we never analyse them beyond these purposes or combine them with other information.

## 2. What personal information we process {#items}

### Without signing in

Alarms, ringing history and settings stay on your device and are never sent to the operator. We process no personal information.

### When you sign in

| Kind | Items | How we get it |
|---|---|---|
| Account (required) | Google account ID (Firebase user ID), email address, name (used as your display name, which you can change) | Google sign-in |
| Account settings (required) | Display language, date and time format, display time zone, 12 or 24-hour clock, the versions of the terms and policy you agreed to, plan, when you joined and changed things | Chosen by you in the app or on the web, or from device settings |
| Devices (required) | Installation ID (a random value the app makes), device type (Android, PC, web), device name (the name set on your phone or its model, on the web the browser and operating system, which you can change), operating system version, app version, alarm engine and time zone data versions, whether the device gets alarms, notification address (Firebase installation ID or notification token, stored encrypted), a value that recognises a reinstall on the same phone, last seen time, when this browser was set to ring | Sent by the app and the browser |
| Sign-in sessions | Session token (only a transformed value is stored), when it was made, last used, expires and last re-authenticated, why it ended | Made when you sign in |
| Alarms and groups | Alarm name, time, repeat days, time zone, start and end dates, on or off, alarm sound, snooze length, dismiss and snooze scope, whether remote dismiss and snooze are allowed, the devices that get the alarm, group name and colour, members and roles, when they joined, response sharing setting, consent to take over ownership, invite links (only a transformed value of the token, who made it, when it expires, how often it was used), the record of moving alarms made on a device before sign-in to the account | Entered by you |
| Ringing and responses | Alarm rounds (planned times), dismiss and snooze actions and when, remote dismiss and snooze records (who to whom), when and why each device started and stopped ringing (with the ringing status sent every 20 seconds while it rings), confirmations that a device got and set an alarm, confirmations that a notification arrived | Dismiss and snooze are done by you in the app and on the web. Ringing status and confirmations are sent automatically by the Android app and the PC app |
| PC sign-in (QR) | The PC's installation ID, name, operating system and app versions, a transformed value of the requesting PC's IP address, the approving phone and account | Sent by the PC app and the phone app |
| Export and deletion requests | When requested, status, the export file | Requested by you |
| Security records | Security audit records (account and target only as shortened, transformed values), records of account deletion, sign-out and consent withdrawal, IP addresses for request limits (in server memory only) | Made while you use the service |
| Accounts made by earlier apps only | Your own confirmation that you are 16 or older, and when | The sign-up screen of apps before November 2026 |

Others also process some information. The operator either never receives it or receives only the result.

| Who | Items | Use |
|---|---|---|
| Google sign-in (Firebase Authentication) | Google account ID, email, name, the profile photo address Google passes on, IP address and browser details at sign-in | Signing in and preventing abuse. The Larmu server never receives your profile photo |
| Google sign-in button (Google Identity Services, the public home page) | When you open the home page: IP address and browser details, the page's origin (https://larmu.app, no path), whether this browser is signed in to Google (Google's cookies) | Showing visitors signed in to Google a “Continue as …” button with their name and photo. Pressing it signs you in as in the Google sign-in row above |
| Google Firebase Cloud Messaging (FCM) | Firebase installation ID, notification content (alarm changes and remote dismiss and snooze commands) | Delivering notifications to the app |
| Cloudflare | IP address, requested address, browser details, time, what is sent to and from the server | Carrying every connection of the web and the apps to the server, blocking attacks |
| Cloudflare Web Analytics | Path of the public page visited, previous page address, browser, operating system and device type, country (estimated from the IP address, which is then not stored), page load performance | Visit counts for the public web pages (no cookies) |

If you send us an email, we process your email address, the name shown in it and what you wrote.

We do not collect your date of birth, location, contacts, photos, microphone, advertising ID or payment details. We do not process sensitive information or unique identifiers such as national ID numbers.

The value that recognises a reinstall on the same phone is made on the phone from the identifier Android gives each app (SSAID). The identifier itself never leaves the phone, and the server transforms the value once more per account before storing it, so it links nothing across accounts.

## 3. Legal bases {#basis}

| Basis | Processing |
|---|---|
| Performing our contract with you (Korean PIPA Art. 15(1)4, GDPR Art. 6(1)(b)) | Account, devices, alarms and groups, ringing and responses, notifications, PC sign-in, export and deletion, support |
| Legitimate interests (Korean PIPA Art. 15(1)6, GDPR Art. 6(1)(f)) | Security records, request limits, backups, visit counts for the public web pages, the Google sign-in button on the public home page |
| Your choice (consent, GDPR Art. 6(1)(a)) | Group response sharing, allowing remote dismiss and snooze. Off by default, and you can turn them off at any time |

We rely on legitimate interests only as far as running the service safely needs, never above your rights. You can object to this processing ([8. Your rights and how to use them](#rights)).

Without the required items you cannot use accounts and groups. You can still use alarms on your device without signing in.

We make no automated decisions (decisions with a significant effect on you, made without a person). We do not process pseudonymised information.

## 4. How long we keep it and how we delete it {#retention}

We delete personal information without delay once its purpose is met. Each kind is kept as follows.

| Information | Kept |
|---|---|
| Account, account settings, alarms, group memberships | Until you delete your account |
| Alarms you deleted | Kept as a deletion mark so your other devices delete them too, and deleted with your account |
| Device details | Until you delete your account. Removing a device ends its access at once, and its notification address goes within 1 day. A web browser's records are deleted 30 days after its sign-in ended (signed out, removed, or expired after 7 days). A device not seen for 90 days stops getting alarms and loses its notification address |
| Sign-in sessions | Expire after 90 days in the app and 7 days on the web. Records are deleted with the device details |
| Ringing and responses | 30 days after the round ends |
| Confirmations that a device got and set an alarm | Only the latest one per alarm and device, deleted with the device details |
| Sync records, request results, confirmations that a notification arrived, records of moving alarms to the account, finished export requests | 30 days |
| Notification queue | 7 days after delivery |
| PC sign-in requests | 24 hours |
| Export files | 15 minutes after they are made |
| Security audit records, records of account deletion, sign-out and consent withdrawal, finished account deletion requests | 90 days (deletion and withdrawal records are kept to apply them again when restoring from a backup; the copy outside the server for the same period) |
| IP addresses for request limits | Until the limit window ends (in server memory only) |
| Support emails | 1 year after the request is closed |
| Backups | Made daily and deleted automatically after a set period. Deleted information stays in backups for at most 30 days |

Operational logs hold no personal information (only the kind of error, where in the code it happened and a request number). Each server component keeps only a fixed amount of recent logs (30 MB) and deletes the oldest first.

### When you delete your account

1. As soon as you ask, every sign-in and device loses access, and your other devices are told to sign out.
2. Your account data on the server is deleted, usually within minutes and at the latest within 7 days. We also ask Firebase Authentication to delete your sign-in account, and Google removes it from its backups within 180 days.
3. Group alarms and groups stay for the remaining members, but your authorship, responses and participation are removed. Groups you own pass to another member, and a group with no members left is archived.
4. An empty account record without name, email or Google ID (a random internal number, its status, and settings such as language and time zone) stays so that the deletion cannot be undone. It does not tell anyone who you were.
5. Alarms already set on an offline device are removed when that device connects again. For a device you will not connect again, clear the app's data on that device.

### How we delete

Records are deleted from the database, and copies left in backups go when the backup files are deleted at the end of their period. We keep nothing on paper.

No personal information is currently kept because a law requires it. If that changes, this policy will name the law, the items and the period.

## 5. Giving information to third parties {#third-party}

We never give your personal information to third parties, except where a law specifically requires it or where it is unavoidable to meet a legal duty (such as a lawful request from an investigative authority).

### What others in your group see

Groups show information to the people you chose. When you join a group, its members see your display name, role, the group alarms and whether you take part. If you turn on response sharing, they see your dismiss and snooze status; if you use remote dismiss or snooze, they see who acted. Response sharing and remote actions are off by default. In a small group, others may still guess who it was even when your name is hidden.

## 6. Processors {#processors}

We have these processors handle personal information for the service. Their data processing terms bind them to use it only for our purposes, keep it safe, limit sub-processing, accept oversight and be liable for damage.

| Processor | Task | Where |
|---|---|---|
| Google LLC (Google sign-in and Firebase Authentication) | Google sign-in and managing sign-in accounts | United States |
| Google LLC (Firebase Cloud Messaging) | Delivering app notifications | The United States and other countries where Google has facilities |
| Cloudflare, Inc. | Carrying web and app connections (HTTPS), blocking attacks, visit counts for the public web pages | The Cloudflare data center nearest you; records mainly in the United States and the European Economic Area (EEA) |
| Oracle (Oracle Cloud Infrastructure) | Servers, database and backups | Republic of Korea (Chuncheon region) |

Support emails reach the operator's Gmail account (section 7, Support emails).

If a processor or task changes, this policy will say so.

## 7. Transfers outside Korea {#transfer}

The processing we leave to Google and Cloudflare moves personal information outside Korea. The transfers in the tables below are processing and storage needed to perform our contract with you, so we disclose them in this policy and transfer them on that basis. Visit counts, the Google sign-in button on the home page and support emails rest on other grounds and are described separately.

### Google LLC

| Item | Details |
|---|---|
| Recipient | Google LLC (1600 Amphitheatre Parkway, Mountain View, CA 94043, USA) |
| Contact | [Firebase privacy contact](https://firebase.google.com/support/privacy/dpo) |
| Countries | Google sign-in (Firebase Authentication): the United States. FCM: the United States and other countries where Google has facilities |
| Items | Google sign-in (Firebase Authentication): Google account ID, email, name, profile photo address, IP address and browser details at sign-in. FCM: Firebase installation ID, notification content (alarm changes and remote dismiss and snooze commands) |
| When and how | Each time you sign in with Google or a notification is delivered, over an encrypted network (TLS) |
| Purpose | Signing in and confirming accounts, delivering app notifications |
| Kept | Google sign-in (Firebase Authentication) data until you delete your Larmu account (Google then removes it from backups within 180 days; sign-in IP addresses for a few weeks). The Firebase installation ID is used for notifications while you are signed in and unregistered when you sign out; Google keeps it under Firebase's retention policy (removed from backups within 180 days of a deletion request). Notification content until it is delivered or its delivery time runs out |

### Cloudflare, Inc.

| Item | Details |
|---|---|
| Recipient | Cloudflare, Inc. (101 Townsend St., San Francisco, CA 94107, USA) |
| Contact | [privacyquestions@cloudflare.com](mailto:privacyquestions@cloudflare.com) |
| Countries | Countries with the Cloudflare data center nearest you (for example Korea or Japan); records mainly in the United States and the European Economic Area (EEA) |
| Items | IP address, requested address, browser details, time, what is sent to and from the server (the encrypted connection is opened in Cloudflare's network and encrypted again on its way to the server) |
| When and how | Each time you open the website or an app talks to the server, over an encrypted network (TLS) |
| Purpose | Carrying connections, blocking attacks |
| Kept | While we use Cloudflare, for Cloudflare's own record periods |

### Visit counts (Cloudflare Web Analytics)

Visit counts for the public web pages are not needed to provide the service; they rest on the operator's legitimate interest (knowing which pages are read, to improve them). They are made on the same Cloudflare connection as above, with no cookies or device identifiers, and the IP address is not stored after estimating the country. The operator sees only totals that tell nobody who you are (visits per page, countries, browser types, load performance). You can block this at any time in the ways below, without any effect on the service.

### The Google sign-in button on the home page

To show visitors signed in to Google its sign-in button, the public home page (larmu.app) loads that button from Google LLC (United States) when it opens. This is not needed to provide the service; it rests on the operator's legitimate interest (making sign-up and sign-in easy). Google receives your IP address, browser details, the page's origin (no path) and, through its cookies, whether you are signed in to Google, and handles them under Google's privacy policy. The operator does not receive them. Nothing signs you in and no account details are passed on until you press the button. To avoid these requests, go straight to the sign-in page (/login) instead of the home page, or block scripts from accounts.google.com in your browser or an extension. Your browser's cookie or sign-in settings alone do not stop them.

### Support emails

Support emails are messages you send yourself to the operator's Gmail address. They are kept in Gmail, run by Google LLC, under Google's terms of service and privacy policy (in the United States and other countries where Google has facilities), and the operator deletes them 1 year after the request is closed. What is kept is your email address, the name shown in the email and what you wrote; if you do not email us, nothing goes to Gmail.

### If you do not want these transfers

- If you do not sign in with Google, nothing goes to Firebase. You then cannot use accounts, groups or syncing between devices, only alarms on your device. What was already transferred is deleted when you delete your account.
- App notifications stop, and the notification address is deleted, when you sign out or remove the device. Without notifications, changes from other devices and remote actions arrive later.
- Cloudflare carries every connection of the service, so it cannot be refused on its own. To avoid it, use only alarms on your device without signing in, or delete your account.
- Visit counts can be blocked with your browser's tracking protection or a content blocker.
- The home page's Google sign-in button makes no request if you go straight to the sign-in page (/login) or block scripts from accounts.google.com. Your browser's cookie or sign-in settings alone do not stop the request.

## 8. Your rights and how to use them {#rights}

You can use these rights over your personal information at any time.

| Right | How |
|---|---|
| Access and export | In the app: Settings, My data, Export my data. On the web: the Account page (larmu.app/account), export. After signing in with Google again, you get a JSON file that stays available for 15 minutes |
| Correction | Change your display name, device names, alarms and groups yourself in the app or on the web. Your email and Google account details are changed in your Google account |
| Deletion (delete account) | In the app: Settings, My data, Delete account. On the web: the Account page (larmu.app/account), delete account. After signing in with Google again. How to do it without the app, and how to ask when you cannot sign in, is on the [support page](/en/support/#delete) |
| Stopping processing and withdrawing consent | Turn off response sharing, remote dismiss and snooze, getting alarms, or ringing in this browser. You can also leave a group or remove a device |
| Anything else | If you have no app, cannot sign in, or need something the above does not cover, email [{OPERATOR_EMAIL}](mailto:{OPERATOR_EMAIL}) |

- We handle email requests within 10 days after confirming it is you, and tell you the result. If we refuse or delay, we tell you why and how to object.
- A legal representative or someone you authorise can also ask, with proof of the authorisation.
- A request may be limited where the law allows, for example if it would harm someone else's rights or interests.
- Please keep your own information accurate and do not infringe other people's personal information.

### Users in the EEA, the UK and Switzerland

The controller of your personal information is the operator, in the Republic of Korea ([13. Privacy officer](#officer)). The operator has no establishment in the EEA or the UK and has not appointed a representative under Article 27 of the GDPR, so please send requests and questions directly to the operator at the email above.

Under the GDPR and the UK GDPR you have the rights of access, rectification, erasure, restriction, portability (export), objection and withdrawal of consent. We answer within one month; for complex requests this can extend by up to two more months, and we will tell you. You can complain to the supervisory authority where you live.

The Republic of Korea has an EU adequacy decision. Transfers to Google and Cloudflare follow the EU-U.S. Data Privacy Framework and each company's standard contractual clauses.

The Google sign-in button on the public home page and the visit counts do not ask for consent; they rest on the operator's legitimate interests (GDPR Art. 6(1)(f)). The operator receives nothing from them that tells who you are, and you can object at any time. Opening the home page sends a request for Google's script, which passes your IP address, browser details and the origin to Google. To avoid it, go straight to the sign-in page (/login) instead of the home page or block scripts from accounts.google.com; your browser's cookie or sign-in settings alone do not stop it. Visit counts can be blocked with tracking protection or a content blocker. The service works the same either way.

### California residents

Section 2 of this policy lists the categories of personal information we collect (identifiers, internet activity, information you enter) and their sources, and section 1 the purposes. We do not sell personal information or share it for targeted advertising. You have the right to know, to delete and to correct, and we will not discriminate against you for using them. We answer requests within 45 days.

## 9. Cookies and similar technologies {#cookies}

The web uses only the storage the service needs. No advertising or tracking cookies.

| Kind | Name or content | Purpose | Kept |
|---|---|---|---|
| Cookie | `__Host-la_session` | Keeping you signed in on the web (HttpOnly, Secure, SameSite=Strict) | 7 days or until you sign out |
| Browser storage (localStorage) | Display language, light or dark appearance, menu layout, ringing in this browser per alarm, the names of the alarm round stores, a mark that you saw a group owner change notice (`larmu.ownerSeen.*`), a mark that you saw the background tab hint (`larmu.ring.hiddenHint`), a mark that the browser's Google account chooser is resting (`larmu.fedcm`, one time value) | Keeping display settings and this browser's ringing settings, not showing a notice you already saw again, sending a browser where the account chooser did not sign you in straight to Google's sign-in page for 7 days | Display settings and the background tab mark until you clear them; ringing settings and owner notice marks deleted when you sign out or sign in as another account; the chooser mark is no longer used after 7 days and stays until you clear it |
| Browser storage (IndexedDB) | Alarm rounds to ring in this browser (one store per account) | Ringing while the tab is open, even when the connection drops | When you sign out, details such as alarm names are removed and the rest goes when the round ends; signing in as another account deletes it at once |
| Browser storage (IndexedDB, Firebase) | `firebase-heartbeat-database`: the dates the Firebase library was used and its version | Added by Firebase to Google sign-in requests to count how its library is used | Deleted when you sign out |
| Session storage (sessionStorage) | Where to return after sign-in (with the invite token if you came from an invite link), a mark that the browser's Google account chooser did not sign you in on this tab (`larmu:fedcmSkip`, one value) | Returning to the page you were on after signing in, sending this tab's next sign-in straight to Google's sign-in page | Deleted as soon as you return from sign-in, or when you close the tab (a value older than 15 minutes is not used); the chooser mark is deleted when you sign in on this tab or close it |
| Session storage (sessionStorage) | The result of a sign-in with the home page's Google button (`larmu:landingSignIn`: the account's internal number, the names and number of browsers this sign-in signed out, whether one of them was set to ring alarms, whether it made the account, the time it was written) | Telling the app page that opens next (the signed-out browsers and that their ringing stopped, the account made notice). The time is used only to drop a record that is old (1 minute) or whose time does not fit | Read once by the app within 1 minute and deleted at once, or deleted when you close the tab (a value older than 1 minute is not used) |
| Session storage (Firebase Authentication) | Progress of a Google sign-in | Handling Google sign-in | Until the sign-in finishes or you close the tab |

Cloudflare Web Analytics uses no cookies or browser storage, and counts visits only on the public web pages. It is blocked from running on the app's pages (sign-in, managing alarms, invites). Cloudflare may set a security cookie while checking a suspicious connection.

The Google sign-in button on the home page lets Google read its own cookies (accounts.google.com) to know whether you are signed in. The operator neither sets nor reads them.

To refuse cookies, block larmu.app or clear its stored data in your browser's cookies and site data settings. Blocking the sign-in cookie stops you from signing in on the web; the Android and PC apps are not affected.

## 10. Phone permissions {#permissions}

The Larmu Android app uses these permissions.

| Permission | Type | Used for |
|---|---|---|
| Exact alarms | Required | Ringing alarms at the set time (on Android 12 and 12L you allow it) |
| Full-screen notifications | Optional | Showing the ringing screen on the lock screen (from Android 14 you can turn it off). Without it, the alarm rings with its notification |
| Notifications | Optional | Showing ringing and status notifications. Without it, ringing notifications may not show |
| Camera | Optional | Reading the QR code for PC sign-in. No photo is saved or sent |

Internet access, network state, vibration, setting alarms again after a restart, waking the screen and device while ringing, and running the ringing service are granted at install and give no access to personal information. You can use the other features without the optional permissions, and change them at any time in your phone's settings.

## 11. How we keep it safe {#security}

We take these measures to keep personal information safe.

- Only the operator can reach the servers and data, and administration happens only over a private network (Tailscale) with key authentication.
- All traffic is encrypted with HTTPS. Notification addresses are stored encrypted; session tokens, invite tokens, QR tokens and the reinstall value are stored only as transformed (hashed) values.
- The server checks the account, device, group membership and consent on every request. The database is never open to the outside.
- Request limits and web security settings (content security policy, HttpOnly and SameSite cookies, CSRF protection) block attacks.
- Security audit records hold accounts and targets only as shortened, transformed values, and operational logs hold no personal information.
- Servers and backups are on Oracle Cloud (Republic of Korea) with encrypted storage. The processor provides the physical security of its data centers.

## 12. Children {#children}

Accounts and groups are for people aged 16 or older ([Terms of Service](/en/terms/)). Under 16, you can use alarms on your device without signing in, and then the operator receives no personal information. If we learn that we hold personal information of a child under 14, we delete it without delay. A legal representative can ask by email to see or delete it.

## 13. Privacy officer {#officer}

The privacy officer, who is responsible for the processing of personal information and handles your concerns, is listed below. We answer questions and reports without delay.

| Item | Details |
|---|---|
| Name | Junhyung Kim |
| Position | Operator (individual developer) |
| Contact | [{OPERATOR_EMAIL}](mailto:{OPERATOR_EMAIL}) |

## 14. Help with privacy concerns {#remedies}

For advice or to settle a dispute about personal information, you can contact these Korean bodies.

| Body | Contact |
|---|---|
| Personal Information Dispute Mediation Committee | 1833-6972 in Korea, [kopico.go.kr](https://www.kopico.go.kr) |
| Personal Information Infringement Report Center (KISA) | 118 in Korea, [privacy.kisa.or.kr](https://privacy.kisa.or.kr) |
| Supreme Prosecutors' Office | 1301 in Korea, [spo.go.kr](https://www.spo.go.kr) |
| Korean National Police Agency | 182 in Korea, [ecrm.police.go.kr](https://ecrm.police.go.kr) |

## 15. Changes to this policy {#changes}

We post any change on this page 7 days before it applies. Changes important to your rights, such as new items or purposes, or giving information to third parties, are posted 30 days before they apply and also announced in the app, on the web or by email.

- Effective: {EFFECTIVE_DATE}
- Previous versions: effective December 4, 2026 and December 2, 2026
