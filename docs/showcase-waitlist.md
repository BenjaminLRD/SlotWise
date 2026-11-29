# Showcase waitlist data (opt-in)

Dummy users and waitlist queues so a demonstration shows realistic waitlist activity on every bookable resource. It is **not**
part of the normal seeder or of start-up: nothing creates it unless you run the command below.

## What it creates

| Record | Details |
|---|---|
| Original users (5) | `Showcase Booker` (`showcase.booker@waitlist.demo.test`) and `Showcase Waitlist 1` to `4` (`showcase.waitlist1…4@waitlist.demo.test`). |
| **Fictional cast (14)** | Varied, invented people such as *Aarav Mehta* (`cast.aarav.mehta@waitlist.demo.test`), *Meera Iyer*, *Liam O'Connor*, *Zoya Qureshi*, *Sofia Marini* … The list is fixed in `ShowcaseWaitlistGenerator.CAST` (not random at run time), so a repeat run and a preview agree. All addresses are `cast.<first>.<last>@waitlist.demo.test` (the `cast.` prefix is this generator's ownership namespace), none matches a real account, and each has a random 24-character password (restricted file only). Role `USER` in every targeted organization. |
| One held slot per resource | The booker books one future slot through the normal booking service (a real `CONFIRMED` reservation), because a waitlist can only be joined for a genuinely occupied time. **Simulated hostel guest rooms get no new slot and no queue**: only a slot an earlier run already made is reused. |
| A base queue per ordinary resource | Waiters 1, 2, 3 (and 4 on every other resource) join, in order, through the normal waitlist service. |
| **Cast queues (about 70 entries)** | On **20 resources** chosen round-robin across organizations and kinds of resource (library rooms and seats, lecture rooms, labs, ELC rooms, Demo University rooms …), 3 to 5 cast members join **after** the waiters already there, in a fixed, varied order. So a queue reads, for example, `waitlist1 > waitlist2 > waitlist3 > aarav.mehta > meera.iyer > kabir.sandhu`: FIFO and positions are visible. The number of cast resources is `slotwise.showcase.waitlist.cast-resources` (default 20, 0 = none). |

The slot is chosen by the real rules: inside the resource's weekly schedule, on its slot grid, at least its notice and at most its
advance limit ahead, in the **resource's own time zone** (`Asia/Kolkata` for Thapar, the organization's own zone elsewhere), and the booking
engine refuses any time that overlaps an existing reservation or maintenance period (the next candidate is tried). Hostel guest rooms keep
their separate simulated-request workflow and are not touched.

It never offers, accepts, promotes or cancels anything, never changes an existing user, membership, reservation or entry, and creates no
notification (the application writes none when someone joins a waitlist). Entries are appended after existing ones; existing queue order never changes.

## Commands

```powershell
.\scripts\showcase-waitlist.ps1 Preview     # read-only: exactly what Generate would create (users, queues, people); changes nothing
.\scripts\showcase-waitlist.ps1 Inspect     # read-only: counts and the FIFO queue of every resource that exists now
.\scripts\showcase-waitlist.ps1 Generate    # create the data; safe to repeat
.\scripts\showcase-waitlist.ps1 Cleanup -ConfirmCleanup DELETE-SHOWCASE-DATA   # remove ONLY the 14 cast accounts and what they own (the five original showcase accounts are protected)
```

The script runs the application jar once in a separate loopback-only JVM (random port, waitlist worker off) with
`slotwise.showcase.waitlist.enabled=true` and `slotwise.showcase.waitlist.command=preview|generate|inspect|cleanup`. The generator
bean and its runner do not exist without those properties. It refuses the `prod` profile. Use `-DbPort`, `-PasswordFile` and
`-Jar` to point it at a scratch copy; `-Organizations` (default `tiet-patiala,demo-university,engineering-faculty`) limits it.

## Idempotency

Users are found by e-mail, memberships by organization and user, the held slot by its idempotency key
(`showcase-<resource id>`), entries by user, resource and exact time (in any status). A repeat run therefore adds nothing; a
slot the booker holds that was cancelled or has passed is left alone rather than re-created.

## Credentials

`.tools\secrets\showcase-waitlist-credentials.txt` (`email,password`, owner-only ACL, created before any password is written).
A password is never printed, logged or reported. If a user already exists but the file is lost, the generator does not touch
the user (an administrator can reset the password through the application).

## Ownership: what cleanup may and may not remove

Two groups of accounts share the domain `@waitlist.demo.test`, so **the domain is never the ownership rule**:

| Group | Accounts | Cleanup |
|---|---|---|
| **Original showcase accounts** (created by the first release of the generator, already on the demo) | `showcase.booker`, `showcase.waitlist1`, `showcase.waitlist2`, `showcase.waitlist3`, `showcase.waitlist4` | **Protected. Never removed by `Cleanup`**, nor their memberships, reservations, waitlist entries or notifications. |
| **Fictional cast** (this generator) | exactly the 14 fixed people `cast.<first>.<last>@waitlist.demo.test` (list: `ShowcaseWaitlistGenerator.CAST`) | Owned. Removed by `Cleanup`. |

**The rule.** A cast account is owned only if **both** its e-mail is exactly one of the 14 cast addresses **and** its full name is that cast member's
name (an allow-list, not a pattern). So an unrelated account in the same domain, a look-alike such as `cast.aarav.mehta.fake@…`, or a `cast.` address with
a different name is never touched. `Cleanup` deletes, in one transaction, only: the cast accounts' waitlist entries, their reservations (the cast
holds none unless someone accepted an offer for them) and the accounts (memberships and notifications go with them). A second `Cleanup` removes nothing.

What `Cleanup` deliberately leaves behind: the original accounts and everything they own, including the fresh holder slots and base queue entries that
a later `Generate` creates through those original accounts. Removing the original five is not supported by this command (it would be a manual,
deliberate act on the demo database).

**See exactly what is eligible before you run anything.** `Preview` and `Inspect` end with a *cleanup scope* section that lists each cast account that
exists with its entry, reservation, membership and notification counts (`would remove: …`), the total, and each original account marked
`PROTECTED (never removed)` with its counts. Other people's entries on those times remain; when a held time is released the normal waitlist engine offers it to them.

## Using it for a demonstration

1. **Preview** (changes nothing): `.\scripts\showcase-waitlist.ps1 Preview` lists the users that would be created, the resources that would get a queue and the
   people in each. **Generate** (explicit, never at start-up): `.\scripts\showcase-waitlist.ps1 Generate`. Safe to repeat.
2. **Verify in the UI.** Sign in as a member of Thapar, open one of the listed resources (for example a library discussion room or a lecture
   room) and its *Waitlist* tab as a manager or administrator: the queue shows the order, the requested time and each entry's state (it deliberately
   names nobody). To see positions personally, sign in as a generated person (e.g. `cast.aarav.mehta@waitlist.demo.test`, password in
   `.tools\secrets\showcase-waitlist-credentials.txt`): *My waitlist* shows the position for each time.
3. **Join and leave.** As a real member, open *Availability* of a resource from the list, choose *Join the waitlist* on the reserved time: you land after
   everyone already waiting; *Leave* from your waitlist entry; the queue is exactly as before.
4. **Offer and acceptance.** As the organization administrator cancel the held reservation of that resource (*Reservations* tab): the normal waitlist
   engine offers the freed time to the first person in line (they get a notification and a countdown). Accept, decline or wait for the offer to expire
   (default 10 minutes; `SLOTWISE_WAITLIST_OFFER_DURATION=PT1M` shortens it) and the next person is offered the time. Do this only on a demonstration
   copy of the data if you do not want to consume the generated queue.
5. **Cleanup** (only when you ask): `.\scripts\showcase-waitlist.ps1 Cleanup -ConfirmCleanup DELETE-SHOWCASE-DATA` removes only the 14 cast accounts
   and what they own (see *Ownership* above); the five original showcase accounts, real users and other demo data are untouched. Run `Preview` first to see the exact list.
