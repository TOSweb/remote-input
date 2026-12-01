# Installing Remote Input

You need two files, both in `dist/`:

| File | Install on |
|---|---|
| `remote-input_1.5.1_all.deb` | Ubuntu 22.04 or newer (tested on 26.04) |
| `remote-input.apk` | Android 9 or newer |

---

## 1. Ubuntu

### Install

```bash
sudo apt install ./remote-input_1.5.1_all.deb
```

Use `apt` rather than `dpkg -i`: apt also installs the dependencies (python3-websockets, python3-evdev, python3-zeroconf, python3-qrcode).

The package:

- installs the server (`remote-input`) and the desktop app (**Remote Input** in the app grid)
- loads the `uinput` kernel module and lets the logged-in desktop user use it, with no group change or re-login
- enables a systemd **user** service, so the server starts with your desktop session

### Start the server

It starts on its own at your next login. To start it now:

```bash
systemctl --user start remote-input
```

Or open **Remote Input** from the app grid and click **Start server**.

### Port

On first start the server picks a random free port, so it never clashes with other software, and keeps using it. The port is shown at the bottom of the **Remote Input** window and in `remote-input status`. If another program takes that port later, the server switches to a new free one by itself, and the phone finds it again automatically.

To use a fixed port instead, put it in `~/.config/remote-input/config.json`:

```json
{"port": 23456}
```

then run `systemctl --user restart remote-input`.

### Firewall (only if ufw is enabled)

```bash
sudo ufw status                    # "Status: inactive" means you can skip this
remote-input status                # shows the port, e.g. "port 24817"
sudo ufw allow from 192.168.0.0/16 to any port 24817 proto tcp    # use your port
sudo ufw allow 5353/udp            # mDNS, so the phone finds the computer automatically
```

With ufw on, a fixed port (above) is easier, since the firewall rule doesn't have to change.

The server also refuses connections from public IP addresses itself.

---

## 2. Android

Copy `remote-input.apk` to the phone and open it. Allow "install unknown apps" for your file manager or browser when Android asks.

Or install it over USB (developer options → USB debugging on):

```bash
adb install -r remote-input.apk
```

---

## 3. Pair the phone (once)

1. On Ubuntu, open **Remote Input** and click **Pair phone**. A QR code and a 6-digit PIN appear, valid for 5 minutes.
2. Scan the QR code, either way:
   - with the phone's **normal camera app** (or Google Lens): tap the link it shows, and Remote Input opens and asks *Pair with …?*
   - or in the app: **Connect → Scan QR**
3. Done. The phone reconnects automatically from then on.

No camera? Tap the computer under *Nearby* (or **Enter address**, using the address and port shown under the QR) and type the PIN.

### Bluetooth instead of Wi-Fi (no server needed)

Pair from the **Remote Input app**, never from Android's own Bluetooth settings. Linux only accepts the phone as a keyboard and mouse when the pairing happens while the app's keyboard mode is on.

1. On Ubuntu: Remote Input → **Pair phone → Over Bluetooth**. Leave this window open: it keeps the computer visible and shows the pairing code.
2. On the phone: Remote Input → **Connect → Bluetooth → Pair a new computer**. Wait for **Keyboard mode is on**.
3. Tap your computer under **Nearby**, then confirm the same code on both screens.
4. The phone connects as keyboard and mouse. The Ubuntu window shows **Connected as keyboard and mouse**.

Later, open the app and tap the computer under *Bluetooth* (it also reconnects at launch).

If the phone was paired the old way, the Ubuntu window says **"Paired as a phone, not as keyboard and mouse"**. Click **Re-pair**, also forget the computer in Android's Bluetooth settings, and pair again as above.

Bluetooth lag: some phones (seen on a Samsung Galaxy A36) flood the link with power-saving requests, which makes the cursor freeze for up to a second. The package handles this automatically: whenever a **phone** connects as keyboard/mouse, the laptop refuses power-saving on that link and disconnects the phone's media/call audio from the laptop, which competes with the mouse traffic (other Bluetooth mice and keyboards are not affected). To keep the phone from reconnecting audio at all: on the phone, Settings → Bluetooth → ⚙ next to the laptop → turn off **Audio** and **Calls**. Check it with `journalctl -u 'remote-input-bt-active@*' -n 5`.

If the phone says **Keyboard mode couldn't start**, another app is using the phone as a Bluetooth keyboard, or the phone maker disabled this feature; use Wi-Fi instead.

---|---|
| See which phones are connected | Open **Remote Input** |
| Kick a phone off | **Disconnect** next to it (it won't auto-reconnect) |
| Remove a phone's access for good | Trash icon next to it under *Paired phones* |
| Do the same from a terminal | `remote-input status` · `remote-input devices` · `remote-input revoke <id>` · `remote-input pair` |
| Read logs | `journalctl --user -u remote-input -f` |

---

## Troubleshooting

| Problem | Fix |
|---|---|
| App says *Server isn't running* | The window shows the reason below the title. For details: `journalctl --user -u remote-input -e` |
| *Port … is already used by another program* | Only happens with a port you fixed in `config.json`. Remove `"port"` from it (or choose another), then `systemctl --user restart remote-input` |
| Log shows *Permission denied opening /dev/uinput* | Log out and back in once (the access rule applies to new sessions), or run `sudo udevadm trigger --name-match=uinput` |
| Phone doesn't list the computer under *Nearby* | Make sure both are on the same Wi-Fi, check the firewall step above, or use **Scan QR** / **Enter address** |
| *Couldn't reach the computer* | Same Wi-Fi? Some routers use "client/AP isolation" on guest networks, which blocks devices from reaching each other |
| Bluetooth: phone says *Connecting…* forever / cursor doesn't move | Open Remote Input on Ubuntu. If the phone shows *Paired as a phone, not as keyboard and mouse*, click **Re-pair** |
| Some symbols type wrong | Text is sent as US-layout key presses. Set the Ubuntu keyboard layout to English (US) or type those symbols on the Keyboard tab |

## Uninstall

```bash
sudo apt remove remote-input
rm -rf ~/.config/remote-input       # paired phones and TLS certificate
```
