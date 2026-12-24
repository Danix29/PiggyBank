# Questions and problems

## The app says the key does not match
The secret of the phone is not the one of your sheet. On the PC run `python -m piggybank_desktop qr` and scan it in Settings → Sync.

## "Your sheet has an old version of the script"
Paste the current `bridge/Code.gs` (with your hash in place of `__SECRET_SHA256__`, which `prepare` does) and publish a **new version** of the same deployment.

## "Google does not let it in"
The script must be published with access for "Anyone". The address never works without the secret.

## The Excel is not updated
Run `python -m piggybank_desktop status`. If it says failures in a row, read `~/.piggybank/desktop.log`. A workbook open in Excel is left for the next run; a header that changed means it is not touched until you run `header` again.

## I lost my phone or the secret
`rotate`, paste the new script, publish a new version, and `qr` on the phone you keep. The old secret stops working at once.

## Amounts show as dots
Discreet mode is on (the eye on the home screen).

## Why is a notification not read?
Only apps enabled in Settings are read, and Android may stop the reader: Settings → Status of the app tells you.
