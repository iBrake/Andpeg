# Data safety answers

For the Play Store version, in Play Console under **Policy and programs > App
content > Data safety**. Checked in December 2026 against Google's
[description of what its ads collect](https://developers.google.com/admob/android/next-gen/privacy/play-data-disclosure)
and its [guide to the form](https://support.google.com/googleplay/android-developer/answer/10787469).
Check them again when updating the ad library.

Everything declared here comes from the ads. Andpeg itself sends nothing off the
phone.

## Data collection and security

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **Yes** |
| Is all of the user data collected by your app encrypted in transit? | **Yes** |
| Which methods of account creation does your app support? | **It doesn't allow users to create an account** |
| Do you provide a way for users to request that their data is deleted? | **No** |

## Data types

Tick these five, and nothing else:

| Section | Tick | Because the ads collect |
|---|---|---|
| Location | Approximate location | The IP address, which can suggest roughly where someone is |
| App activity | App interactions | Opening the app, taps, and views of ads |
| App info and performance | Crash logs | Crashes |
| App info and performance | Diagnostics | Launch time, freezes and battery use |
| Device or other IDs | Device or other IDs | The advertising ID and app set ID |

## Data usage and handling

The answers are the same for all five:

| Question | Answer |
|---|---|
| Is this data collected, shared, or both? | **Both** (Google counts as a third party) |
| Is this data processed ephemerally? | **No** |
| Is this data required, or can users choose? | **Data collection is required** |
| Why is it collected? | **Analytics**, **Advertising or marketing**, and **Fraud prevention, security, and compliance** |
| Why is it shared? | The same three |

"Required" is right even though some people can refuse consent. Google only allows
"optional" if everyone can choose, wherever they are, and the consent form isn't shown
in every country.

## What not to tick

* **Videos, audio files, or files and docs.** Videos are only handled on the phone, which
  Google says not to declare. Sharing one doesn't count either, as people choose to do
  that themselves.
* **Precise location.** Andpeg doesn't ask for any location.

## Related questions on the App content page

| Question | Answer |
|---|---|
| Does your app contain ads? | **Yes** |
| Does your app use an advertising ID? | **Yes**, for the same three purposes |
| Privacy policy | https://github.com/iBrake/Andpeg/blob/main/PRIVACY.md |
