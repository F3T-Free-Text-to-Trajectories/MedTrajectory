#!/usr/bin/env python3
"""
Generate a fully synthetic, privacy-preserving example dataset for MedTrajectory.

Nothing here is derived from real patient records. Trajectories are simulated from simple
rules (first-line choice, response, tolerability, adherence, clozapine after repeated
failure) and rendered as short clinical-style notes plus structured prescribing records,
so the tool can be demonstrated, tested and reused without access to real clinical records.

Usage:
    python3 tools/generate_synthetic_data.py --patients 80 --seed 42 --out sample-data

Some patients also get correspondence that copies older text, to show copied-text detection (README: Copied
text): a clinic letter, an amended copy of it a few days later (copy-forward: counts as fresh), and a bundle
months or years later that pastes the letter in (copied: counted on the letter, not again) together with a
forwarded email from an earlier date that was never uploaded on its own (placed at the email's date). These
are added after the other notes with their own random generator, so the rest of the dataset is unchanged.

Some patients also get a medication review that lists their past treatment as dated lines ("Oct 2016 - aripiprazole
15mg ..."), newest first under a "Current" line, built from their own prescribing records. These come last, again
with their own random generator.
"""
import argparse
import csv
import datetime as dt
import os
import random
import hashlib
import re

FIRST_LINE = ["risperidone", "olanzapine", "aripiprazole", "quetiapine", "amisulpride"]
SECOND_LINE = ["aripiprazole", "olanzapine", "risperidone", "amisulpride", "lurasidone", "haloperidol"]
LAI = {"paliperidone": ("Xeplion", "100mg", "monthly"), "aripiprazole": ("Abilify Maintena", "400mg", "monthly"),
       "zuclopenthixol": ("zuclopenthixol decanoate", "200mg", "every 2 weeks"),
       "haloperidol": ("haloperidol decanoate", "50mg", "every 4 weeks")}
DOSES = {"risperidone": ["2mg", "3mg", "4mg", "6mg"], "olanzapine": ["5mg", "10mg", "15mg", "20mg"],
         "aripiprazole": ["10mg", "15mg", "20mg", "30mg"], "quetiapine": ["200mg", "400mg", "600mg"],
         "amisulpride": ["200mg", "400mg", "800mg"], "lurasidone": ["37mg", "74mg"],
         "haloperidol": ["2mg", "5mg", "10mg"], "clozapine": ["200mg", "300mg", "400mg", "450mg"],
         "sertraline": ["50mg", "100mg"], "mirtazapine": ["15mg", "30mg"], "lorazepam": ["1mg"],
         "procyclidine": ["5mg"], "hyoscine": ["300 micrograms"], "lithium": ["400mg", "800mg"],
         "valproate": ["500mg", "1000mg"], "metformin": ["500mg"], "paliperidone": ["100mg"],
         "zuclopenthixol": ["200mg"], "promethazine": ["25mg"], "zopiclone": ["7.5mg"]}
SIDE_EFFECTS = {"olanzapine": ["weight gain", "sedation", "increased appetite", "raised cholesterol"],
                "risperidone": ["raised prolactin", "sexual dysfunction", "stiffness", "tremor"],
                "aripiprazole": ["akathisia", "insomnia", "restlessness", "nausea"],
                "quetiapine": ["sedation", "postural hypotension", "weight gain"],
                "amisulpride": ["raised prolactin", "galactorrhoea", "amenorrhoea"],
                "lurasidone": ["akathisia", "nausea"],
                "haloperidol": ["stiffness", "tremor", "acute dystonic reaction", "akathisia"],
                "clozapine": ["hypersalivation", "constipation", "sedation", "tachycardia", "neutropenia"],
                "paliperidone": ["raised prolactin", "tremor"], "zuclopenthixol": ["stiffness", "sedation"]}
BRAND = {"olanzapine": "Zyprexa", "risperidone": "Risperdal", "aripiprazole": "Abilify", "quetiapine": "Seroquel",
         "clozapine": "Clozaril", "amisulpride": "Solian", "lurasidone": "Latuda"}
NOTE_TYPES = ["Progress note", "Outpatient letter", "Ward review", "CPA review", "Pharmacy review",
              "Home treatment team note"]


ORIGINAL_PATIENTS = 80
DATA_EXTRACT = dt.date(2026, 11, 30)
# first-line antipsychotics in early intervention services, roughly as prescribed in the UK
FIRST_LINE_WEIGHTS = {"aripiprazole": 30, "olanzapine": 26, "risperidone": 20, "quetiapine": 14, "amisulpride": 10}
# what is tried next, by why the last drug stopped: metabolic or sedating -> aripiprazole; raised prolactin ->
# aripiprazole; akathisia or restlessness -> a sedating drug; lack of response -> olanzapine, amisulpride, risperidone
NEXT_AFTER_EFFECT = {
    "weight gain": {"aripiprazole": 6, "amisulpride": 2, "lurasidone": 2}, "increased appetite": {"aripiprazole": 6, "amisulpride": 2, "lurasidone": 2},
    "raised cholesterol": {"aripiprazole": 6, "lurasidone": 3, "amisulpride": 1}, "sedation": {"aripiprazole": 6, "amisulpride": 2, "risperidone": 2},
    "postural hypotension": {"aripiprazole": 5, "amisulpride": 3, "risperidone": 2},
    "raised prolactin": {"aripiprazole": 7, "quetiapine": 2, "olanzapine": 1}, "galactorrhoea": {"aripiprazole": 7, "quetiapine": 3},
    "amenorrhoea": {"aripiprazole": 7, "quetiapine": 3}, "sexual dysfunction": {"aripiprazole": 6, "quetiapine": 2, "olanzapine": 2},
    "akathisia": {"quetiapine": 4, "olanzapine": 4, "risperidone": 2}, "restlessness": {"quetiapine": 4, "olanzapine": 4, "risperidone": 2},
    "insomnia": {"olanzapine": 5, "quetiapine": 5}, "nausea": {"olanzapine": 4, "risperidone": 3, "quetiapine": 3},
    "stiffness": {"aripiprazole": 5, "olanzapine": 3, "quetiapine": 2}, "tremor": {"aripiprazole": 5, "olanzapine": 3, "quetiapine": 2},
    "acute dystonic reaction": {"aripiprazole": 5, "olanzapine": 3, "quetiapine": 2}}
NEXT_AFTER_NO_RESPONSE = {"olanzapine": 35, "amisulpride": 30, "risperidone": 20, "aripiprazole": 15}


def weighted(rng, weights, exclude=()):
    options = [(d, w) for d, w in weights.items() if d not in exclude]
    if not options:
        return None
    return rng.choices([d for d, _ in options], weights=[w for _, w in options])[0]


def cap(s):
    return s[0].upper() + s[1:]


class Patient:
    def __init__(self, idx, rng, start):
        self.id = f"SYN-{idx:04d}"
        self.rng = rng
        self.start = start
        self.notes = []          # (date, type, text)
        self.records = []        # (date, raw string)
        self.structured = rng.random() < 0.65
        self.rx_rng = random.Random(f"records-{idx}")   # string seed: the same on every run
        # patients after the first 80 follow UK prescribing patterns (weighted first line, switch by reason); the first
        # 80 keep the uniform choices they were generated with, so their notes and records do not change
        self.patterned = idx > ORIGINAL_PATIENTS

    def note(self, date, text, ntype=None):
        self.notes.append((date, ntype or self.rng.choice(NOTE_TYPES), text))

    def dispense(self, drug, start, end, lai=False):
        if not self.structured:
            return
        # The draws below are kept exactly as they were, so the notes generated after them stay the same; the records
        # themselves come from rx_rng: a review every 8-12 weeks for tablets, the depot's own interval for injections.
        d = start
        while d <= end:
            if self.rng.random() < 0.92 and not (lai and drug in LAI):
                self.rng.choice(DOSES.get(drug, ["10mg"]))
                self.rng.choice(["tablets", "TABLETS", "tabs", "orodispersible tablets"])
                self.rng.random()
            d += dt.timedelta(days=28)
        r = self.rx_rng
        if lai and drug in LAI:
            brand, strength, every = LAI[drug]
            step = 14 if "2 weeks" in every else 28
            d = start
            while d <= end:
                if r.random() < 0.95:
                    self.records.append((d, f"{brand} {strength} injection"))
                d += dt.timedelta(days=step + r.randint(-2, 2))
            return
        doses = DOSES.get(drug, ["10mg"])
        k = r.randrange(len(doses))
        form = r.choice(["tablets", "TABLETS", "tabs", "orodispersible tablets"])
        name = drug.upper() if r.random() < 0.4 else cap(drug)
        d = start + dt.timedelta(days=r.randint(0, 5))
        while d <= end:
            if r.random() < 0.92:  # missing records are realistic
                self.records.append((d, f"{name} {doses[k]} {form}"))
            if r.random() < 0.25:  # the dose is changed at a review
                k = max(0, min(len(doses) - 1, k + r.choice([-1, 1])))
            d += dt.timedelta(days=r.choice([56, 70, 84]) + r.randint(-6, 6))


def filler(rng):
    return rng.choice([
        "Seen with care coordinator.", "Mental state examination: casually dressed, good rapport.",
        "Engaging with the early intervention team.", "Discussed vocational support and college plans.",
        "Family meeting held with mother present.", "Sleeping and eating adequately.",
        "No current risk issues identified.", "Attending the hearing voices group.",
        "Physical health monitoring up to date.", "Mood subjectively 'okay'.", "Lives with parents.",
        "Plan to review in clinic in four weeks."])


def mention_name(rng, drug):
    if drug in BRAND and rng.random() < 0.12:
        return BRAND[drug]
    return drug if rng.random() < 0.7 else cap(drug)


def simulate(p: Patient):
    rng = p.rng
    date = p.start
    tried = []
    failures_eff = 0
    adverse_count = 0
    on_lai = False
    current = weighted(rng, FIRST_LINE_WEIGHTS) if p.patterned else rng.choice(FIRST_LINE)
    end_of_follow_up = p.start + dt.timedelta(days=rng.randint(700, 2600))
    if p.patterned:                                   # no notes or records after the data extract
        end_of_follow_up = min(end_of_follow_up, DATA_EXTRACT)
    p.note(date, f"First episode psychosis. Assessed by the early intervention service. "
                 f"Commenced {mention_name(rng, current)} {rng.choice(DOSES[current])} "
                 f"{rng.choice(['nocte', 'once daily', 'od', 'at night'])}. {filler(rng)}", "Initial assessment")
    if rng.random() < 0.3:
        p.note(date + dt.timedelta(days=2), "Lorazepam 1mg PRN prescribed for agitation on the ward.", "Ward review")
        p.dispense("lorazepam", date, date + dt.timedelta(days=30))

    comeds = []
    if rng.random() < 0.35:
        comeds.append(rng.choice(["sertraline", "mirtazapine"]))
    if rng.random() < 0.12:
        comeds.append(rng.choice(["lithium", "valproate"]))
    comed_started = {}

    while date < end_of_follow_up:
        tried.append(current)
        trial_start = date
        is_cloz = current == "clozapine"
        outcome_roll = rng.random()
        if is_cloz:
            outcome = "good" if outcome_roll < 0.8 else ("adverse" if outcome_roll < 0.92 else "none")
        else:
            outcome = ("good" if outcome_roll < 0.42 else "none" if outcome_roll < 0.68
                       else "adverse" if outcome_roll < 0.86 else "nonadherent")
        length = rng.randint(90, 300) if outcome != "good" else rng.randint(400, 1500)
        trial_end = min(trial_start + dt.timedelta(days=length), end_of_follow_up)
        p.dispense(current, trial_start, trial_end, lai=on_lai)

        # Co-medications start partway into the first trial
        for c in comeds:
            if c not in comed_started and rng.random() < 0.6:
                cd = trial_start + dt.timedelta(days=rng.randint(30, 120))
                comed_started[c] = cd
                why = "low mood" if c in ("sertraline", "mirtazapine") else "mood instability"
                p.note(cd, f"Started {c} {rng.choice(DOSES[c])} for {why}. Continue {current}.")
                p.dispense(c, cd, min(cd + dt.timedelta(days=rng.randint(200, 900)), end_of_follow_up))

        # Interim notes during the trial
        n = max(2, length // rng.randint(35, 70))
        se_pool = SIDE_EFFECTS.get(current, ["sedation"])
        se = rng.choice(se_pool)
        for k in range(1, n + 1):
            d = trial_start + dt.timedelta(days=int(k * length / (n + 1)))
            if d >= trial_end:
                break
            name = mention_name(rng, current)
            parts = [filler(rng)]
            frac = k / n
            if outcome == "good":
                parts.append(rng.choice([
                    f"Good response to {name}, mental state much improved.",
                    f"Remains on {name} {rng.choice(DOSES[current])} with good effect.",
                    f"Mental state settled on {name}. No tremor, stiffness or akathisia.",
                    f"Continue {name}. Denies side effects.",
                    f"Psychotic symptoms in remission on {name}."]))
                if frac > 0.4 and rng.random() < 0.25:
                    parts.append(f"Reports mild {se} on {name}, not wishing to change treatment.")
            elif outcome == "none":
                parts.append(rng.choice([
                    f"{cap(name)} increased to {DOSES[current][-1]}.",
                    f"Partial response to {name} so far.",
                    f"Persistent auditory hallucinations despite {name} {DOSES[current][-1]}.",
                    f"No improvement in positive symptoms on {name}.",
                    f"Poor response to {name}; ongoing paranoid delusions."]))
                if rng.random() < 0.3:
                    parts.append(f"Adherence to {name} confirmed by family.")
            elif outcome == "adverse":
                parts.append(rng.choice([
                    f"Reports {se} since starting {name}.",
                    f"Developed {se} on {name}. Monitoring.",
                    f"Taking {name} {rng.choice(DOSES[current])} nocte; complains of {se}."]))
                if current == "haloperidol" and "procyclidine" not in comed_started and rng.random() < 0.6:
                    comed_started["procyclidine"] = d
                    parts.append("Procyclidine 5mg started due to stiffness on haloperidol.")
                    p.dispense("procyclidine", d, trial_end)
            else:  # non-adherence
                parts.append(rng.choice([
                    f"He has not been taking his {name} regularly.",
                    f"Partial adherence to {name} reported by family.",
                    f"Non-adherent with oral {name}; relapse signs noted.",
                    f"Stopped taking {name} two weeks ago."]))
            if not is_cloz and rng.random() < 0.08 and failures_eff >= 1:
                parts.append("Consider clozapine if no response to current treatment.")
            if rng.random() < 0.1 and tried[:-1]:
                parts.append(f"Previously on {tried[-2]}.")
            p.note(d, " ".join(parts))

        if is_cloz and outcome == "good":
            # Clozapine-specific notes and augmentation
            if rng.random() < 0.5:
                d = trial_start + dt.timedelta(days=60)
                p.note(d, "Hypersalivation on clozapine. Hyoscine hydrobromide 300 micrograms nocte started.",
                       "Pharmacy review")
                p.dispense("hyoscine", d, trial_end)
            if rng.random() < 0.3:
                d = trial_start + dt.timedelta(days=200)
                p.note(d, "Residual symptoms on clozapine. Aripiprazole 5mg added as augmentation; "
                          "this also helps with weight gain.", "CPA review")
                p.dispense("aripiprazole", d, trial_end)
                for k in range(1, 4):
                    p.note(d + dt.timedelta(days=60 * k), f"Continues clozapine {rng.choice(DOSES['clozapine'])} "
                                                         f"and aripiprazole 5mg. Mental state stable.")

        if outcome == "good" and not is_cloz and rng.random() < 0.12:
            # Antipsychotic polypharmacy: second antipsychotic added and never removed
            other = rng.choice([x for x in ["aripiprazole", "quetiapine", "haloperidol"] if x != current])
            d = trial_start + dt.timedelta(days=rng.randint(100, 250))
            if d < trial_end:
                p.note(d, f"{cap(other)} {rng.choice(DOSES[other])} added for breakthrough symptoms. "
                          f"Continue {current}.")
                p.dispense(other, d, trial_end)
                for k in range(1, 3):
                    dd = d + dt.timedelta(days=90 * k)
                    if dd < trial_end:
                        p.note(dd, f"Remains on {current} and {other}.")

        date = trial_end
        if date >= end_of_follow_up:
            if outcome == "good":
                p.note(date, f"Remains well on {current}. {filler(rng)}", "CPA review")
            break

        # End of trial: decide what next
        if outcome == "good":
            break
        if outcome == "none":
            failures_eff += 1
        if outcome == "adverse":
            adverse_count += 1
        if failures_eff >= 2 and "clozapine" not in tried and rng.random() < 0.75:
            nxt = "clozapine"
        elif outcome == "nonadherent":
            nxt = rng.choice(list(LAI.keys()))
            on_lai = True
        elif p.patterned:
            table = NEXT_AFTER_NO_RESPONSE if outcome == "none" else NEXT_AFTER_EFFECT.get(se, NEXT_AFTER_NO_RESPONSE)
            nxt = weighted(rng, table, tried) or weighted(rng, NEXT_AFTER_NO_RESPONSE, tried) or "clozapine"
            on_lai = False
        else:
            choices = [x for x in SECOND_LINE if x not in tried]
            nxt = rng.choice(choices) if choices else "clozapine"
            on_lai = False

        name = mention_name(rng, current)
        if nxt == "clozapine":
            delay = rng.randint(30, 400)
            if failures_eff >= 2:
                p.note(date, f"Inadequate response to {name}. Treatment resistant schizophrenia. "
                             f"Discussed clozapine; patient wishes to think about it.", "CPA review")
                # bridging: stay on current until clozapine
                p.dispense(current, date, date + dt.timedelta(days=delay))
                date = date + dt.timedelta(days=delay)
            p.note(date, f"{cap(name)} stopped. Clozapine titration commenced as an inpatient, "
                         f"target {rng.choice(DOSES['clozapine'])}.", "Ward review")
            current = "clozapine"
            on_lai = False
            continue

        reason = {"none": rng.choice(["due to lack of response", "because of persistent psychotic symptoms",
                                      "as ineffective"]),
                  "adverse": f"due to {se}",
                  "nonadherent": "following non-adherence and relapse"}[outcome]
        style = rng.random()
        nname = mention_name(rng, nxt)
        if on_lai and nxt in LAI:
            brand, dose, freq = LAI[nxt]
            p.note(date, f"Switched from oral {name} to {brand} {dose} {freq} depot {reason}.", "CPA review")
        elif style < 0.4:
            p.note(date, f"Switched from {name} to {nname} {rng.choice(DOSES[nxt])} {reason}.")
        elif style < 0.75:
            p.note(date, f"{cap(name)} was stopped {reason} and {nname} {rng.choice(DOSES[nxt])} was started.")
        else:
            p.note(date, f"{cap(name)} discontinued {reason}.")
            p.note(date + dt.timedelta(days=rng.randint(3, 20)),
                   f"Commenced {nname} {rng.choice(DOSES[nxt])} {rng.choice(['od', 'nocte', 'bd'])}. {filler(rng)}")
        if outcome == "adverse" and current == "olanzapine" and rng.random() < 0.4:
            p.note(date + dt.timedelta(days=30), "Metformin 500mg started for antipsychotic-induced weight gain.")
            p.dispense("metformin", date + dt.timedelta(days=30), end_of_follow_up)
        current = nxt

    # Occasional hypothetical / declined mentions
    if rng.random() < 0.15 and "clozapine" not in tried:
        d = p.start + dt.timedelta(days=rng.randint(200, 700))
        p.note(d, "Clozapine was offered; he declined clozapine at this stage.", "Outpatient letter")


ALL_DRUGS = sorted(set(DOSES) | set(LAI), key=lambda d: (-len(d), d))   # fixed order: sets are unordered


def drugs_in(text):
    low = text.lower()
    return [d for d in ALL_DRUGS if d in low]


def correspondence(pid, notes, rng):
    """Copied-text examples for one patient: (date, type, text) notes, or none if the history is too short."""
    with_drug = [(d, t, x) for d, t, x in notes if drugs_in(x)]
    if len(with_drug) < 3:
        return []
    first_d, _, first_x = with_drug[rng.randint(0, len(with_drug) // 3)]
    later = [n for n in with_drug if (n[0] - first_d).days >= 240]
    if not later:
        return []
    bundle_d, _, now_x = later[rng.randint(0, len(later) - 1)]
    drug, now_drug = drugs_in(first_x)[0], drugs_in(now_x)[0]
    dose = rng.choice(DOSES.get(drug, ["a stable dose"]))
    effect = rng.choice(SIDE_EFFECTS.get(drug, ["drowsiness"]))
    letter = (f"Dear Dr ZZZZZ, Thank you for asking me to see ZZZZZ in the outpatient clinic today. He is currently "
              f"taking {drug} {dose} daily, which he takes regularly with support from his family. He reports some "
              f"{effect}, which he finds manageable, and he says the voices are quieter than they were last month. "
              f"There were no concerns about his risk to himself or to others. We agreed to continue {drug} at the "
              f"same dose for now and to review him again in clinic in three months, with routine blood tests "
              f"beforehand. Yours sincerely, ZZZZZ, Consultant Psychiatrist.")
    amended = letter + " Addendum: blood test results were received today and are within the normal range."
    old_email_d = first_d - dt.timedelta(days=rng.randint(200, 500))
    old_drug = rng.choice([d for d in FIRST_LINE if d != drug])
    email = (f"-----Original Message-----\nFrom: ZZZZZ\nSent: {old_email_d.day} {old_email_d.strftime('%B %Y')}\n"
             f"Subject: medication query\nHe is taking {old_drug} {rng.choice(DOSES[old_drug])} at night and asked "
             f"whether it could be changed because of side effects.")
    bundle = (f"Correspondence bundle received from the GP practice and uploaded for reference. Today he remains on "
              f"{now_drug} and was seen briefly when he collected his prescription.\n\n{letter}\n\n{email}")
    return [(first_d, "Clinic letter", letter),
            (first_d + dt.timedelta(days=rng.randint(2, 6)), "Clinic letter", amended),
            (bundle_d + dt.timedelta(days=1), "Correspondence", bundle)]


RECORD_NAMES = {**{v[0].lower(): k for k, v in LAI.items()}, **{v.lower(): k for k, v in BRAND.items()}}
NAMES = {"valproate": "sodium valproate"}
MONTHS = ["Jan", "Feb", "March", "April", "May", "June", "July", "Aug", "Sept", "Oct", "Nov", "Dec"]


def record_drug(raw):
    low = raw.lower()
    for brand, drug in sorted(RECORD_NAMES.items(), key=lambda x: -len(x[0])):
        if brand in low:
            return drug
    found = drugs_in(low)
    return found[0] if found else None


def period_label(a, b, rng):
    """How a clinician might write the months from a to b (dates on the 1st)."""
    if a == b:
        return f"{MONTHS[a.month - 1]} {a.year}"
    if b.year == a.year and b.month == a.month + 1:
        return f"{MONTHS[a.month - 1]} & {MONTHS[b.month - 1]} {a.year}"
    if b.year == a.year + 1 and a.month == 12 and b.month == 1:
        return f"Dec - Jan {b.year}"
    if a.month == 1 and b.month == 12:
        return f"{a.year}" if a.year == b.year else f"{a.year} - {b.year}"
    joiner = rng.choice([" - ", " to ", " – "])
    return f"{MONTHS[a.month - 1]} {a.year}{joiner}{MONTHS[b.month - 1]} {b.year}"


def medication_review(records, rng):
    """A medication review listing past treatment as dated lines, newest first: (date, type, text), or None."""
    courses = {}                              # drug -> [[first, last, dose], ...], records within 130 days joined
    for d, raw in sorted(records):
        drug = record_drug(raw)
        if not drug or drug == "metformin":
            continue
        m = re.search(r"\d+(?:\.\d+)?\s?(?:mg|micrograms)", raw)
        dose = m.group(0) if m else ""
        c = courses.setdefault(drug, [])
        if c and (d - c[-1][1]).days <= 130:
            c[-1][1], c[-1][2] = d, dose
        else:
            c.append([d, d, dose])
    cuts = sorted({x for c in courses.values() for s0, e0, _ in c for x in (s0, e0 + dt.timedelta(days=14))})
    periods = []                              # [start, end, {drug: dose}]: spans on the same set of drugs
    for a0, b0 in zip(cuts, cuts[1:]):
        on = {drug: dose for drug, c in courses.items() for s0, e0, dose in c
              if s0 <= a0 and b0 <= e0 + dt.timedelta(days=14)}
        if not on:
            continue
        if periods and set(periods[-1][2]) == set(on) and periods[-1][1] >= a0 - dt.timedelta(days=1):
            periods[-1][1] = b0
        else:
            periods.append([a0, b0, on])
    periods = [[x.replace(day=1), (y - dt.timedelta(days=1)).replace(day=1), on] for x, y, on in periods
               if (y - x).days >= 21]
    if len(periods) < 4:
        return None
    review_d = periods[-1][1] + dt.timedelta(days=rng.randint(10, 25))
    current, history = periods[-1], list(reversed(periods[:-1]))[:6]

    def drug_list(drugs):
        parts = [f"{cap(NAMES.get(x, x))} {dose}".strip() for x, dose in sorted(drugs.items())]
        return parts[0] if len(parts) == 1 else ", ".join(parts[:-1]) + " and " + parts[-1]

    lines = ["Medication review / summary", "",
             f"Current – {drug_list(current[2])}, {rng.choice(['settled', 'tolerating well', 'engaging with the ward'])}.", ""]
    notes_after = ["limited response.", "partial response.", "adherence variable.", "", "", "stopped at review."]
    for i, (a, b, drugs) in enumerate(history):
        label = period_label(a, b, rng)
        if i == len(history) - 1 and len(history) > 2:
            label = f"ADMISSION {MONTHS[a.month - 1]} {a.year}"
        lines.append(f"{label} – {drug_list(drugs)}{', ' + rng.choice(notes_after) if rng.random() < 0.6 else ''}".rstrip(", "))
        if i == 1:
            lines.append("ADMISSION – admitted informally after a relapse; bloods and ECG on admission.")
        lines.append("")
    allergy = allergy_entry(history, current, review_d)
    if allergy:
        lines += [allergy, ""]
    lines.append("Plan: continue current treatment and review in clinic in six weeks.")
    return review_d, "Medication review", "\n".join(lines)


# reactions a review might record under allergies / adverse reactions, as clinicians write them
REACTIONS = {"haloperidol": ["EPSE", "acute dystonia"], "olanzapine": ["weight gain"], "clozapine": ["hypersalivation"],
             "quetiapine": ["sedation", "weight gain"], "risperidone": ["raised prolactin", "EPSE"],
             "paliperidone": ["raised prolactin"], "amisulpride": ["raised prolactin"], "aripiprazole": ["akathisia"],
             "lurasidone": ["akathisia"], "lithium": ["tremor"], "valproate": ["weight gain", "tremor"],
             "sertraline": ["nausea"], "mirtazapine": ["sedation", "weight gain"]}


def allergy_entry(history, current, review_d):
    """An allergies / adverse-reaction entry naming an earlier drug (not a current one) and its reaction, or None.
    Its own random stream, so the rest of the review is unchanged."""
    arng = random.Random(f"allergy-{review_d.isoformat()}")
    past = sorted({x for _, _, drugs in history for x in drugs if x in REACTIONS} - set(current[2]))
    if not past:
        return None
    drug = arng.choice(past)
    entry = f"{cap(NAMES.get(drug, drug))} – {arng.choice(REACTIONS[drug])}"
    return arng.choice([f"b) Allergies and/or side effects\nDrug allergies: {entry}",
                        f"Adverse drug reactions: {entry}",
                        f"Allergies / sensitivities\nNo known food allergies. Drug allergies: {entry}"])


# What a later note records after a drug was stopped (MedTrajectory shows these with the course, as "After stopping")
ANTIDEPRESSANTS = {"sertraline", "mirtazapine"}
RESOLVES = {"olanzapine": "sedation", "risperidone": "stiffness", "aripiprazole": "akathisia", "quetiapine": "sedation",
            "amisulpride": "raised prolactin", "lurasidone": "akathisia", "haloperidol": "stiffness",
            "clozapine": "hypersalivation", "paliperidone": "raised prolactin", "zuclopenthixol": "stiffness"}


# a second side effect that plausibly goes with the first, for a dechallenge sentence with one of each
ALSO_PERSISTS = {"sedation": "weight gain", "hypersalivation": "weight gain", "raised prolactin": "weight gain"}


def after_stop_note(records, kind, rng):
    """A progress note a few months after one of the patient's courses ended, saying what happened since the stop
    (kind: resolved, relapse, improvement, withdrawal, new). Returns (date, type, text) or None."""
    courses = {}                              # drug -> [[first, last], ...], records within 130 days joined
    for d, raw in sorted(records):
        drug = record_drug(raw)
        if not drug or drug == "metformin":
            continue
        c = courses.setdefault(drug, [])
        if c and (d - c[-1][1]).days <= 130:
            c[-1][1] = d
        else:
            c.append([d, d])
    last = max(d for d, _ in records)
    # withdrawal symptoms after an antidepressant; everything else after an antipsychotic (all of them are in RESOLVES)
    fits = (lambda dr: dr in ANTIDEPRESSANTS) if kind == "withdrawal" else (lambda dr: dr in RESOLVES)
    options = []
    for drug, cs in sorted(courses.items()):
        for s0, e0 in cs:
            note_d = e0 + dt.timedelta(days=60 + (hash_days(drug, e0) % 90))
            on = [x for x, cs2 in sorted(courses.items()) if x != drug for a, b in cs2 if a <= note_d <= b + dt.timedelta(days=30)]
            if fits(drug) and note_d < last and on and drug not in on and (e0 - s0).days >= 28:
                options.append((note_d, drug, sorted(on, key=lambda x: (x not in RESOLVES, x))[0]))   # an antipsychotic first
    if not options:
        return None
    note_d, drug, now = rng.choice(options)
    name, now_name = NAMES.get(drug, drug), NAMES.get(now, now)
    said = {"resolved": f"Since stopping {name} the {RESOLVES.get(drug, 'stiffness')} has settled.",
            "relapse": f"Relapsed after stopping {name} and needed a brief admission.",
            "improvement": f"Much more alert since stopping {name}.",
            "withdrawal": f"Dizzy and nauseous for two weeks since stopping {name}, likely discontinuation symptoms; "
                          "these have now passed.",
            "new": f"Reports insomnia since stopping {name}; sleep hygiene advice given.",
            # dechallenge wording (21 Dec 2026): positive and negative, each side effect read in its own clause
            "persisted": f"Since stopping {name} the {RESOLVES.get(drug, 'stiffness')} has continued; to monitor.",
            "persisted_despite": f"{RESOLVES.get(drug, 'stiffness').capitalize()} persists despite stopping {name}; "
                                 "physical health team to review.",
            "mixed": f"Since stopping {name} the {RESOLVES.get(drug, 'stiffness')} has settled but the "
                     f"{ALSO_PERSISTS.get(RESOLVES.get(drug, 'stiffness'), 'tremor')} has persisted.",
            "eased": f"Since stopping {name} the {RESOLVES.get(drug, 'stiffness')} has eased."}[kind]
    text = (f"Seen for review. Remains on {now_name}, taking it regularly. {said} "
            f"Mental state stable, no new risks identified. Plan: continue {now_name} and review in three months.")
    return note_d, "Progress note", text


# Notes showing how MedTrajectory reads requests, drugs named only in discussion, and labelled side effects that its
# vocabulary lacks (decisions of 12 Dec; README: Requests and drugs named for comparison, "Other" side effects)
UNLISTED_EFFECTS = ["hair thinning", "vivid dreams", "nasal congestion", "hiccups", "night sweats"]


def discussion_note(records, kind, rng):
    """A progress note during the patient's last course of an antipsychotic (so no earlier course is reclassified):
    kind "request" (asks to stop it and try another), "discussion" (another drug named only in discussion) or
    "other" (a labelled side effect the vocabulary lacks). Returns (date, type, text) or None."""
    courses = {}
    for d, raw in sorted(records):
        drug = record_drug(raw)
        if drug in RESOLVES:
            c = courses.setdefault(drug, [])
            if c and (d - c[-1][1]).days <= 130:
                c[-1][1] = d
            else:
                c.append([d, d])
    if not courses:
        return None
    last = max(d for d, _ in records)
    drug, (s0, e0) = max(((dr, c) for dr, cs in courses.items() for c in cs), key=lambda x: x[1][1])
    if (e0 - s0).days < 90 or (last - e0).days > 60:          # a course still running at the end of follow-up
        return None
    note_d = s0 + dt.timedelta(days=(e0 - s0).days // 2)
    name = NAMES.get(drug, drug)
    other = sorted((x for x in RESOLVES if x not in courses and x != "clozapine"), key=lambda x: (hash_days(x, note_d), x))
    if not other:
        return None
    alt = NAMES.get(other[0], other[0])
    said = {"request": f"She is requesting to stop {name} and try {alt}, having read about it online; agreed to discuss "
                       f"this with the consultant before any change.",
            "discussion": f"Asked about weight gain associated with {alt} and whether this is also associated with "
                          f"clozapine; information leaflets given.",
            "other": f"Reports {rng.choice(UNLISTED_EFFECTS)} as a side effect of {name}; reassured, to monitor."}[kind]
    text = (f"Seen for review. Remains on {name}, taking it regularly. {said} "
            f"Mental state stable, no new risks identified. Plan: continue {name} and review in three months.")
    return note_d, "Progress note", text


# SYN-0013, the patient used in demos, gets hand-written notes and records on top of its simulated ones so that one
# timeline shows most of what MedTrajectory does. Within its simulated story (olanzapine, lurasidone, risperidone,
# paliperidone depot): what followed the olanzapine stop, a side effect carried from the sentence before, and a relapse
# recalled after the risperidone stop for non-adherence. Then its story is extended: paliperidone stops working
# (treatment resistance), clozapine is refused, amisulpride fails, clozapine starts (clozapine delay) with
# hypersalivation and aripiprazole augmentation (antipsychotic polypharmacy), a clinic letter with an amended copy and a
# bundle that pastes it in with an older email, a typographic apostrophe, an "Other" side effect, a request to stop and
# a drug named in discussion. Fixed text and dates, no random draws; added last, so every other note and record keeps
# its ID.
SHOWCASE_ID = "SYN-0013"
SHOWCASE_LETTER = ("Dear Dr ZZZZZ, Thank you for asking me to see ZZZZZ in the outpatient clinic today. He is currently "
                   "taking clozapine 400mg daily, which he takes regularly with support from his family. He reports some "
                   "hypersalivation, which he finds manageable, and he says the voices are quieter than they were last "
                   "month. There were no concerns about his risk to himself or to others. We agreed to continue clozapine "
                   "at the same dose for now and to review him again in clinic in three months, with routine blood tests "
                   "beforehand. Yours sincerely, ZZZZZ, Consultant Psychiatrist.")
SHOWCASE_NOTES = [
    ("2021-06-28", "Progress note", "Seen for review. Remains on lurasidone, taking it regularly. Since stopping "
                                    "olanzapine the sedation has settled. No new risks identified."),
    ("2021-08-16", "Pharmacy review", "Taking lurasidone 74mg in the morning. Troubled by akathisia in the evenings."),
    ("2022-06-20", "Progress note", "Seen for review. Remains on paliperidone, depot given on time. Relapsed after "
                                    "stopping risperidone and needed a brief admission. No new risks identified."),
    ("2024-09-30", "CPA review", "Persistent auditory hallucinations despite paliperidone 100mg. Depot given on time; "
                                 "adherence to paliperidone confirmed. Consider clozapine if no response to current "
                                 "treatment."),
    ("2024-10-28", "CPA review", "Poor response to paliperidone; ongoing paranoid delusions. Treatment resistant "
                                 "schizophrenia. Discussed clozapine; patient wishes to think about it."),
    ("2024-11-25", "Outpatient letter", "Clozapine was offered; he declined clozapine at this stage. Switched from "
                                        "paliperidone to amisulpride 400mg because of persistent psychotic symptoms."),
    ("2025-02-17", "Progress note", "Partial response to amisulpride so far. No tremor, stiffness or akathisia."),
    ("2025-04-14", "CPA review", "No improvement in positive symptoms on amisulpride. Discussed clozapine again; he "
                                 "now agrees to go ahead."),
    ("2025-05-12", "Ward review", "Amisulpride stopped. Clozapine titration commenced as an inpatient, target 400mg."),
    ("2025-06-23", "Pharmacy review", "Taking clozapine 300mg nocte. Troubled by hypersalivation at night. "
                                      "Hyoscine hydrobromide 300 micrograms nocte started."),
    ("2025-08-18", "CPA review", "Good response to clozapine, mental state much improved."),
    ("2025-09-29", "Clinic letter", SHOWCASE_LETTER),
    ("2025-10-03", "Clinic letter", SHOWCASE_LETTER + " Addendum: blood test results were received today and are "
                                                      "within the normal range."),
    ("2025-11-03", "CPA review", "Residual symptoms on clozapine. Aripiprazole 5mg added as augmentation."),
    ("2026-01-12", "Progress note", "Continues clozapine 400mg and aripiprazole 5mg. Mental state stable. He’s back at "
                                    "the hearing voices group, and his mother says he’s sleeping better."),
    ("2026-03-09", "Progress note", "Seen for review. Remains on clozapine, taking it regularly. Reports night sweats as "
                                    "a side effect of clozapine; reassured, to monitor."),
    ("2026-05-11", "Progress note", "Seen for review. Remains on clozapine, taking it regularly. He is requesting to stop "
                                    "clozapine and try cariprazine, having read about it online; agreed to discuss this "
                                    "with the consultant before any change."),
    ("2026-07-13", "Progress note", "Asked about weight gain associated with olanzapine and whether this is also "
                                    "associated with clozapine; information leaflets given. Continues clozapine 400mg "
                                    "and aripiprazole 5mg."),
    ("2026-10-05", "Correspondence", "Correspondence bundle received from the GP practice and uploaded for reference. "
                                     "Today he remains on clozapine and was seen briefly when he collected his "
                                     "prescription.\n\n" + SHOWCASE_LETTER + "\n\n-----Original Message-----\n"
                                     "From: ZZZZZ\nSent: 4 August 2025\nSubject: medication query\nHe is taking "
                                     "clozapine 350mg at night and the hypersalivation is troubling him. Please "
                                     "advise."),
    ("2026-11-23", "Progress note", "Mental state settled on clozapine. No tremor, stiffness or akathisia."),
    # added 21 Dec 2026, after the others so that their IDs stay: weight gain on olanzapine that persisted after the stop
    # (a negative dechallenge, beside the sedation that settled), and the akathisia on lurasidone resolving after its stop
    ("2021-01-11", "Progress note", "Seen for review. Taking olanzapine 10mg at night. Weight gain of 5kg since starting "
                                    "olanzapine; dietary advice given."),
    ("2021-05-17", "Physical health review", "Remains on lurasidone and metformin, taking them regularly. The weight "
                                             "gain has persisted despite stopping olanzapine."),
    ("2022-01-24", "Progress note", "Seen for review. Remains on risperidone, taking it regularly. The akathisia has "
                                    "resolved since stopping lurasidone. No new risks identified."),
]


def showcase_records():
    """Prescribing records added for SYN-0013's extended story: (date, raw). The depot monthly, tablets at a review
    every 8-10 weeks, clozapine every 4 weeks (dispensed with blood monitoring), to the end of its existing records."""
    out = []

    def every(raw, first, last, days):
        d, last = dt.date.fromisoformat(first), dt.date.fromisoformat(last)
        while d <= last:
            out.append((d, raw))
            d += dt.timedelta(days=days)
    every("Xeplion 100mg injection", "2024-09-03", "2024-11-20", 28)
    every("Amisulpride 400mg tabs", "2024-11-27", "2025-05-08", 56)
    every("Clozapine 300mg tablets", "2025-05-14", "2025-08-10", 28)
    every("Clozapine 400mg tablets", "2025-08-13", "2027-09-15", 28)
    every("Hyoscine hydrobromide 300 micrograms tablets", "2025-06-25", "2026-03-31", 70)
    every("Aripiprazole 5mg tabs", "2025-11-05", "2027-09-15", 70)
    return sorted(out)


def hash_days(drug, d):
    return int(hashlib.sha256(f"{drug}{d.isoformat()}".encode()).hexdigest()[:6], 16)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--patients", type=int, default=80)
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--out", default="sample-data")
    a = ap.parse_args()
    rng = random.Random(a.seed)
    os.makedirs(a.out, exist_ok=True)
    notes, meds = [], []
    for i in range(1, a.patients + 1):
        # the first 80 start in 2016-2020 as before; later patients start up to 2024, so calendar views reach the present
        start = dt.date(2016, 1, 1) + dt.timedelta(days=rng.randint(0, 1800 if i <= ORIGINAL_PATIENTS else 3200))
        p = Patient(i, random.Random(rng.random()), start)
        simulate(p)
        for d, t, text in sorted(p.notes, key=lambda x: x[0]):
            notes.append((p.id, d.isoformat(), t, text))
        for d, raw in sorted(p.records):
            meds.append((p.id, raw, d.isoformat()))
    # correspondence copying older text, for about a quarter of the patients (own generator: nothing above changes)
    crng, by_patient, extra = random.Random(a.seed + 1000), {}, []
    for pid, d, t, text in notes:
        by_patient.setdefault(pid, []).append((dt.date.fromisoformat(d), t, text))
    for pid in sorted(by_patient):
        if crng.random() < 0.25:
            extra += [(pid, d.isoformat(), t, x) for d, t, x in correspondence(pid, by_patient[pid], crng)]
    notes += extra
    # medication reviews written as dated history lines, for some patients with enough history (own generator again)
    rrng, rec_by_patient, reviews = random.Random(a.seed + 2000), {}, []
    for pid, raw, d in meds:
        rec_by_patient.setdefault(pid, []).append((dt.date.fromisoformat(d), raw))
    for pid in sorted(rec_by_patient):
        if rrng.random() < 0.6:
            r = medication_review(rec_by_patient[pid], rrng)
            if r:
                reviews.append((pid, r[0].isoformat(), r[1], r[2]))
    notes += reviews
    # notes recording what happened after a drug was stopped, two of each kind (own generator; SYN-0013 left out)
    arng, after = random.Random(a.seed + 3000), []
    need = {"withdrawal": 2, "resolved": 2, "relapse": 2, "new": 2, "improvement": 1}   # rarest first
    for pid in sorted(rec_by_patient):
        if pid == "SYN-0013" or arng.random() >= 0.5:
            continue
        for kind in [k for k, n in need.items() if n]:
            r = after_stop_note(rec_by_patient[pid], kind, arng)
            if r:
                after.append((pid, r[0].isoformat(), r[1], r[2])); need[kind] -= 1
                break
    notes += after
    # notes on requests, drugs named only in discussion and labelled side effects (own generator; SYN-0013 left out)
    drng, discussed = random.Random(a.seed + 4000), []
    need = {"request": 2, "discussion": 2, "other": 2}
    used = {x[0] for x in after}
    for pid in sorted(rec_by_patient):
        if pid == "SYN-0013" or pid in used or drng.random() >= 0.5:
            continue
        for kind in [k for k, n in need.items() if n]:
            r = discussion_note(rec_by_patient[pid], kind, drng)
            if r:
                discussed.append((pid, r[0].isoformat(), r[1], r[2])); need[kind] -= 1
                break
    notes += discussed
    # SYN-0013's hand-written additions, last, so every other note and record keeps its ID
    notes += [(SHOWCASE_ID, d, t, x) for d, t, x in SHOWCASE_NOTES]
    meds += [(SHOWCASE_ID, raw, d.isoformat()) for d, raw in showcase_records()]
    # notes on dechallenge wording (added 21 Dec 2026; own generator), after everything else so every earlier note keeps
    # its ID: a side effect that continued after a stop, one that persists despite it, one sentence with one of each,
    # and one that eased
    xrng, dechallenge = random.Random(a.seed + 5000), []
    need = {"persisted": 1, "persisted_despite": 1, "mixed": 1, "eased": 1}
    used |= {x[0] for x in discussed}
    for pid in sorted(rec_by_patient):
        if pid == SHOWCASE_ID or pid in used or xrng.random() >= 0.5:
            continue
        for kind in [k for k, n in need.items() if n]:
            r = after_stop_note(rec_by_patient[pid], kind, xrng)
            if r:
                dechallenge.append((pid, r[0].isoformat(), r[1], r[2])); need[kind] -= 1
                break
    notes += dechallenge
    with open(os.path.join(a.out, "notes.csv"), "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["note_id", "patient_id", "date", "note_type", "text"])
        w.writerows([f"SYN-N{i:06d}", *row] for i, row in enumerate(notes, 1))
    with open(os.path.join(a.out, "medications.csv"), "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["record_id", "patient_id", "medication", "date"])
        w.writerows([f"SYN-M{i:06d}", *row] for i, row in enumerate(meds, 1))
    print(f"{a.patients} synthetic patients, {len(notes)} notes ({len(extra)} of them correspondence copying older "
          f"text, {len(reviews)} medication reviews with dated history lines, {len(after)} notes on what followed a stop, "
          f"{len(discussed)} on requests, discussion and labelled side effects, {len(dechallenge)} on dechallenges), plus "
          f"hand-written additions for {SHOWCASE_ID}, "
          f"{len(meds)} medication records -> {a.out}/")


if __name__ == "__main__":
    main()
