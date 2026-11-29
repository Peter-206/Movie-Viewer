# Put Movie Shelf on your TV

Takes about 10 minutes. Go slowly, one step at a time. Nothing here can break your TV.

You need: the TV remote, this PC, and both on the **same Wi-Fi**.

---

## Part 1 — On the TV: unlock developer mode

1. Press the **Home** button on the remote.
2. Go to the **gear icon (Settings)** in the top-right corner.
3. Go to **System** → **About**.
4. Scroll down to **Android TV OS build**.
5. Press **OK** on it **7 times** in a row.
   - You'll see "You are now a developer!" ✅
6. Press **Back** once. There's now a new item: **Developer options**. Open it.
7. Turn **ON**: **USB debugging**. Say **OK** if it warns you.
8. If you also see **Wireless debugging**, turn that **ON** too and open it.
   - Write down the **IP address and port** it shows, for example `192.168.1.50:37215`.
9. If there's **no** Wireless debugging: go to Settings → **Network & Internet** → your Wi-Fi → write down the **IP address**, for example `192.168.1.50`.

---

## Part 2 — On the PC: open the command window

1. Press the **Windows key**, type `powershell`, and press **Enter**.
2. Copy this line, paste it into the blue window (right-click pastes), and press **Enter**:

```
cd E:\Tools\android\sdk\platform-tools
```

---

## Part 3 — Connect the PC to the TV

**Pick ONE of these, A or B:**

### A) Your TV had "Wireless debugging" (newer TVs)

1. On the TV, in Wireless debugging, choose **Pair device with pairing code**. A 6-digit code and an `IP:port` appear.
2. On the PC, type this, using the IP:port **from the pairing screen**:

```
.\adb pair 192.168.1.50:41234
```

3. It asks for the code. Type the 6 digits and press **Enter**. It should say **Successfully paired**.
4. Now connect, using the IP:port from the **main** Wireless debugging screen (a different port!):

```
.\adb connect 192.168.1.50:37215
```

### B) No Wireless debugging (older TVs)

```
.\adb connect 192.168.1.50:5555
```

- A box pops up **on the TV** asking to allow debugging. Tick **Always allow** and choose **OK**.

✅ Either way, it should say **connected to …**

> Says "failed" or "unauthorized"? Look at the TV for a popup and press OK, then run the same `connect` line again.

---

## Part 4 — Install the app

Copy, paste, Enter:

```
.\adb install -r E:\Movie-Viewer\.playback\delivery\MovieShelfTV-0.5.1.apk
```

Wait until it says **Success** ✅. That's the hard part done!

---

## Part 5 — Start sharing on the PC

1. Open the **Movie Shelf Host** app on the PC.
2. **Choose folder** → pick your movies folder.
3. **This PC's address** → pick the one that starts with `192.168.` (or `10.`), **not** `127.0.0.1`.
4. Type a **password** (12+ characters) and remember it.
5. Click **Start sharing**.
6. If Windows asks about the firewall: click **Allow**.
7. Leave this window open. It shows an **Address** and a **Pairing code**.

---

## Part 6 — On the TV: add your PC

1. On the TV home screen, go to **Apps** and open **Movie Shelf**.
   - If you can't see it: Apps → **See all apps**.
2. Go to **Sources** at the top → **Add server**.
3. Type in, using the remote:
   - the **Address** from the PC (just the numbers, e.g. `192.168.1.20`);
   - the **Pairing code** from the PC;
   - your **password**.
4. Press **OK**. Your movies show up. 🍿

---

## If something goes wrong

| What you see | What to do |
|---|---|
| `adb connect` keeps failing | Make sure the TV and PC are on the same Wi-Fi, and check the IP again. |
| "unauthorized" | Look at the TV screen for an "Allow debugging?" popup and press OK. |
| The TV can't find the server | The host window must stay open and say "Sharing is on". Check the address isn't `127.0.0.1`. |
| No posters, or it won't play | Tell Claude what the TV shows. |

When you're done, you can turn **USB debugging** back off on the TV if you like. The app stays installed.
