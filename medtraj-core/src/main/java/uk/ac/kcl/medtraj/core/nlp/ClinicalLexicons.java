package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

/**
 * Cue lexicons for psychiatric medication narratives (UK spelling and NHS prescribing
 * shorthand). These are deliberately transparent so that clinicians and lived-experience
 * advisors can review exactly what the rule-based extractor looks for.
 */
public final class ClinicalLexicons {

    private ClinicalLexicons() {
    }

    // ---------------------------------------------------------------- actions
    public static final Lexicon<MedicationAction> ACTIONS = new Lexicon<MedicationAction>()
            .add(MedicationAction.SWITCH_TO,
                    "switch(?:ed|ing)?", "chang(?:ed|ing|e) (?:over )?(?:from|to)", "cross[- ]?(?:taper|titrat)\\w*",
                    "transferred (?:from|to)", "converted (?:from|to)", "replaced (?:with|by)", "transitioned (?:from|to)")
            .add(MedicationAction.STOP,
                    "stop(?:ped|ping|s)?", "discontinu\\w*", "ceas(?:ed|ing|e)", "withdrawn", "withdrew",
                    "came off", "taken off", "tapered off", "weaned off", "no longer (?:on|taking|prescribed)",
                    "self[- ]discontinued", "d/?c'?d")
            .add(MedicationAction.START,
                    "start(?:ed|ing|s)?", "commenc\\w*", "initiat\\w*", "introduc(?:ed|ing|e)", "prescribed",
                    "trial of", "trialled", "begun", "began", "re-?started", "newly started", "titrated onto")
            .add(MedicationAction.INCREASE,
                    "increas(?:ed|ing|e)", "up-?titrat\\w*", "titrated up", "dose (?:was )?raised", "raised to",
                    "uptitrat\\w*")
            .add(MedicationAction.DECREASE,
                    "reduc(?:ed|ing|e|tion)", "decreas(?:ed|ing|e)", "lowered", "tapered", "down-?titrat\\w*",
                    "titrated down")
            .add(MedicationAction.CONTINUE,
                    "continu(?:e|ed|es|ing)", "remains? on", "maintained on", "currently (?:on|taking)",
                    "is on", "taking regular", "established on", "stable on");

    /** Words that make an action cue part of a medication switch. */
    public static boolean isSwitchCue(Hit<MedicationAction> hit) {
        return hit.value() == MedicationAction.SWITCH_TO;
    }

    // ---------------------------------------------------------------- treatment response
    public static final Lexicon<ResponseCategory> RESPONSES = new Lexicon<ResponseCategory>()
            .add(ResponseCategory.NONE,
                    "no (?:clear |significant |meaningful |real )?(?:response|improvement|benefit|effect)",
                    "not (?:responded|improved|settled|effective|helpful|helped)",
                    "has not (?:responded|improved|helped)", "did not (?:respond|improve|help)",
                    "ineffective", "lack of (?:response|efficacy|effect|improvement)",
                    "inadequate (?:response|effect)", "poor (?:response|effect)", "failed to respond",
                    "unresponsive", "treatment[- ]resistan(?:t|ce)", "refractory",
                    "persistent (?:psychotic |positive |auditory )?(?:symptoms|hallucinations|delusions)",
                    "ongoing (?:psychotic |positive )?(?:symptoms|hallucinations|delusions)",
                    "minimal (?:response|improvement|benefit)")
            .add(ResponseCategory.WORSENING,
                    "relaps(?:e|ed|ing)", "deteriorat\\w*", "worsen(?:ing|ed)", "acutely unwell",
                    "re-?admitted", "readmission", "exacerbation", "decompensat\\w*")
            .add(ResponseCategory.PARTIAL,
                    "partial (?:response|benefit|improvement|remission)", "partially (?:responded|effective|improved)",
                    "some (?:improvement|response|benefit)", "modest (?:improvement|response|benefit)",
                    "slight (?:improvement|response)", "limited (?:response|improvement|benefit)",
                    "residual (?:psychotic )?symptoms")
            .add(ResponseCategory.GOOD,
                    "good (?:response|effect|benefit)", "responded (?:well|positively)", "responding well",
                    "significant(?:ly)? improve(?:ment|d)", "much improved", "marked(?:ly)? improve(?:ment|d)",
                    "improved", "improvement", "settled", "remission", "remitted", "symptoms (?:have )?resolved",
                    "stable", "stabilised", "well on", "effective", "beneficial", "helpful", "helped");

    // ---------------------------------------------------------------- adherence
    public static final Lexicon<Adherence> ADHERENCE = new Lexicon<Adherence>()
            .add(Adherence.NON_ADHERENT,
                    "non-?adheren\\w*", "non-?complian\\w*", "poor (?:adherence|compliance|concordance)",
                    "partial (?:adherence|compliance)", "not (?:been )?taking", "stopped taking",
                    "missed (?:\\w+ )?(?:doses|depots?|injections?)", "covertly (?:stopped|discontinued)",
                    "self[- ]discontinued", "erratic(?:ally)? (?:taking|adherence)")
            .add(Adherence.REFUSED,
                    "refus(?:ed|es|ing|al)", "declin(?:ed|es|ing)", "unwilling to (?:take|try|start|consider)",
                    "does not want to (?:take|try|start)")
            .add(Adherence.ADHERENT,
                    "adherent", "compliant", "good (?:adherence|compliance|concordance)", "concordant",
                    "taking (?:it|this|medication|medications) (?:regularly|as prescribed)");

    // ---------------------------------------------------------------- certainty / temporality
    public static final Lexicon<Certainty> CERTAINTY = new Lexicon<Certainty>()
            .add(Certainty.NEGATED,
                    "never (?:been on|taken|tried|prescribed)", "not (?:currently |presently |now |still )?on(?: any)?", "no history of",
                    "declined", "refused", "contraindicated")
            .add(Certainty.HYPOTHETICAL,
                    "consider(?:ing|ed)?", "may (?:benefit|need|consider|require)", "could (?:try|consider|start)",
                    "would (?:consider|benefit|recommend)", "plan(?:ning)? to (?:start|commence|initiate|switch|trial)",
                    "discussed", "option of", "options? (?:include|including)", "if (?:no|there is)", "might",
                    "recommend(?:ed|ing)?", "suggest(?:ed|ing)?", "to be reviewed", "potential(?:ly)?",
                    "awaiting", "referred for", "(?:was |been )?offered", "proposed")
            .add(Certainty.HISTORICAL,
                    // an allergy to a drug records a reaction when it was taken before (see AllergySections)
                    "allerg(?:y|ic) to", "(?:adverse|bad) reaction to",
                    "previously", "in the past", "history of", "historically", "prior (?:trial|treatment)",
                    "previous (?:trial|treatment|episode)", "had been on", "has been on in the past", "was on",
                    "\\d+ years ago", "past trials? of", "over (?:the|many|several|a number of) years",
                    "(?:has|have|had) (?:previously |also )?(?:tried|trialled|had (?:a )?trials? of)",
                    "(?:treatment|medication|drug) history",
                    // what followed an earlier stop of unknown date ("weight gain since stopping olanzapine", "relapsed
                    // after coming off olanzapine", "sedation persists despite stopping olanzapine"): not a stop on the
                    // note's date, and no exposure
                    "(?:since|after|despite) (?:stopping|stopped|discontinuing|discontinued|ceasing|ceased|coming off|came off)");

    /**
     * A time frame a month or more in the past ("at the end of last year she reduced her citalopram", "in 2019 he
     * was switched from risperidone to aripiprazole"): every medication in that clause is a historical mention,
     * unless a present-tense cue ("currently on") applies to it. More recent frames ("2 weeks ago") stay current.
     */
    public static final Lexicon<Certainty> PAST_TIME_FRAME = new Lexicon<Certainty>()
            .add(Certainty.HISTORICAL,
                    "(?:at the (?:start|beginning|end) of |in |during |over |since )?last (?:year|summer|winter|spring|autumn|month)",
                    "(?:\\d+|a|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|several|a few|few|many) (?:months?|years?) ago",
                    "earlier (?:this|last) year", "the (?:previous|preceding) year", "back in", "in (?:19|20)\\d\\d",
                    "(?:a|one|two|several|a few|some) years? (?:back|before)");

    /**
     * Hypothetical cues that apply only to the medication that follows them in the same clause
     * ("was wondering if sulpiride…", "asked about clozapine", "keen to try aripiprazole"). They are directional
     * because the same words after a current medication describe something else ("sulpiride 200mg bd, asked
     * about side effects").
     */
    public static final Lexicon<Certainty> HYPOTHETICAL_BEFORE_DRUG = new Lexicon<Certainty>()
            .add(Certainty.HYPOTHETICAL,
                    "wonder(?:s|ed|ing)? (?:if|whether|about)", "(?:was|is|were|are) wondering",
                    "ask(?:s|ed|ing)? (?:about|whether|if|for|to (?:try|start|switch|change|go back))",
                    "(?:enquir|inquir)(?:es|ed|ing|y) (?:about|whether|if|re)",
                    "(?:keen|wants?|wanted|wish(?:es|ed)?|would like|willing|hoping|hopes?|prefers?|preferred|eager) "
                            + "(?:to (?:try|trial|start|restart|re-start|go back (?:on|to)|switch (?:to|back to)|change to|be (?:started|put) on))",
                    "interested in(?: trying| starting| switching to)?", "open to(?: trying)?",
                    "(?:not sure|unsure|uncertain) (?:whether|if|about)", "whether (?:to|or not to|he|she|they)",
                    "(?:could|might|may|should|would) (?:try|trial|switch to|change to|go back (?:on|to)|restart|re-start)",
                    "thinking (?:about|of)", "think(?:s)? about", "possibility of", "query",
                    // a request to try or start a drug is not a decision ("requesting to ... try lamotrigine"); a request
                    // to stop or reduce one leaves it current (RequestedChanges)
                    "request(?:s|ed|ing)? to (?:try|trial|start|switch|change)",
                    "(?:and|or) (?:to )?(?:try|trial)");

    /**
     * A drug named for comparison, general knowledge or discussion, not as the patient's treatment ("a side effect also
     * associated with clozapine", "unlike olanzapine, aripiprazole ...", "weight gain associated with olanzapine"):
     * hypothetical. Only the drug right after the cue, not the list it starts.
     */
    public static final Lexicon<Certainty> COMPARISON_BEFORE_DRUG = new Lexicon<Certainty>()
            .add(Certainty.HYPOTHETICAL,
                    "(?:also )?associated with", "also (?:seen|found|reported|occurs?|caused) with", "similar to", "unlike",
                    "(?:compared|in comparison) (?:to|with)", "as (?:is the case )?with");

    /**
     * Cues that the medication that follows is taken now ("currently on 2.5mg aripiprazole"). They keep that mention
     * current when a history cue elsewhere in the sentence is about something else ("... and was previously on 5mg").
     */
    public static final Lexicon<Certainty> CURRENT_BEFORE_DRUG = new Lexicon<Certainty>()
            .add(Certainty.CURRENT,
                    "(?:is |are )?(?:currently|presently|now) (?:on|taking|prescribed|receiving|maintained on|having)",
                    "(?:is|are) (?:still |now )?(?:on|taking)", "remains? on", "continues? (?:on|to take)",
                    "maintained on", "current (?:medication|treatment|dose)s? (?:is|are|of|includes?)");

    /** Hypothetical cues that apply to the medication just before them ("sulpiride could be an option"). */
    public static final Lexicon<Certainty> HYPOTHETICAL_AFTER_DRUG = new Lexicon<Certainty>()
            .add(Certainty.HYPOTHETICAL,
                    "(?:could|would|might|may) (?:be|have been) (?:an? )?(?:options?|alternatives?|better|preferable|"
                            + "helpful|beneficial|useful|worth (?:a try|trying|considering)|considered|tried|suitable)",
                    "(?:is|are|as|remains?) (?:an? )?(?:options?|alternatives?|possibilit(?:y|ies))", "worth (?:a try|trying|considering)",
                    "(?:may|might|could) help", "to be (?:considered|discussed|tried)");

    // ---------------------------------------------------------------- side effects
    public static final Lexicon<String> SIDE_EFFECTS = new Lexicon<String>()
            .add("Weight gain", "weight gain", "gain(?:ed|ing)? (?:\\d+ ?kgs? (?:in )?)?weight", "gained \\d+ ?kgs?",
                    "weight (?:has )?increased", "increase in weight", "raised bmi", "obesity")
            .add("Increased appetite", "increased appetite", "appetite (?:has )?increased", "hyperphagia")
            .add("Sedation", "sedation", "sedated", "over-?sedat\\w*", "drows(?:y|iness)", "somnolence",
                    "excessive sleepiness", "tiredness", "lethargy", "lethargic", "fatigue", "sleeping excessively")
            .add("Akathisia", "akathisia", "inner restlessness", "restlessness", "restless legs")
            .add("Extrapyramidal symptoms", "extrapyramidal (?:side effects|symptoms)", "epses?", "parkinsonism",
                    "parkinsonian", "rigidity", "stiffness", "cogwheel(?:ing)?", "bradykinesia", "shuffling gait")
            .add("Tremor", "tremors?", "shak(?:y|iness|ing hands)")
            .add("Tardive dyskinesia", "tardive dyskinesia", "dyskinesia", "orofacial movements",
                    "involuntary movements")
            .add("Dystonia", "dystonia", "dystonic reaction", "oculogyric crisis")
            .add("Hyperprolactinaemia", "hyperprolactina?emia", "(?:raised|elevated|high) prolactin",
                    "prolactin (?:is |was )?(?:raised|elevated|high)", "galactorrho?ea", "amenorrho?ea", "gynaecomastia")
            .add("Sexual dysfunction", "sexual dysfunction", "sexual side effects", "erectile dysfunction",
                    "(?:reduced|low|loss of) libido", "anorgasmia")
            .add("Hypersalivation", "hypersalivation", "drooling", "sialorrho?ea", "excess(?:ive)? saliva")
            .add("Constipation", "constipat\\w*", "ileus", "gastrointestinal hypomotility")
            .add("Neutropenia", "neutropenia", "agranulocytosis", "low neutrophils?", "low white (?:cell|blood cell) count")
            .add("QTc prolongation", "qtc? prolongation", "prolonged qtc?", "qtc? (?:is |was )?prolonged")
            .add("Metabolic disturbance", "dyslipida?emia", "(?:raised|high|elevated) (?:cholesterol|lipids|triglycerides)",
                    "hyperglyca?emia", "(?:raised|elevated|high) (?:hba1c|glucose|blood sugar)", "diabetes",
                    "metabolic syndrome", "insulin resistance")
            .add("Dizziness / hypotension", "dizz(?:y|iness)", "postural hypotension", "orthostatic hypotension",
                    "light-?headed(?:ness)?", "hypotension")
            .add("Tachycardia", "tachycardia", "palpitations")
            .add("Nausea / GI upset", "nausea", "nauseous", "vomiting", "diarrho?ea", "stomach upset", "gi upset")
            .add("Myocarditis", "myocarditis", "cardiomyopathy")
            .add("Seizures", "seizures?", "fits")
            .add("Insomnia", "insomnia", "poor sleep", "difficulty sleeping")
            .add("Headache", "headaches?")
            .add("Neuroleptic malignant syndrome", "neuroleptic malignant syndrome", "nms")
            .add("Hyponatraemia", "hyponatra?emia", "low sodium")
            .add("Hypothyroidism", "hypothyroid(?:ism)?", "raised tsh")
            .add("Renal impairment", "renal impairment", "reduced egfr", "kidney (?:damage|impairment)")
            .add("Lithium toxicity", "lithium toxicity", "toxic lithium level")
            .add("Rash", "rash", "stevens-johnson")
            .add("Emotional blunting", "emotional(?:ly)? blunt\\w*", "feeling flat", "numbness of emotions")
            .add("Cognitive slowing", "cognitive (?:slowing|impairment|dulling)", "memory problems", "poor concentration");

    // ---------------------------------------------------------------- doses and administration
    public static final Lexicon<String> DOSES = new Lexicon<String>()
            .add("dose", "\\d+(?:\\.\\d+)?\\s?(?:mg|mcg|micrograms?|g|ml|units)(?:\\s?/\\s?(?:day|week|month|\\d+ ?weeks))?");

    public static final Lexicon<String> FREQUENCIES = new Lexicon<String>()
            .add("once daily", "od", "o\\.d\\.", "once daily", "once a day", "daily")
            .add("twice daily", "bd", "b\\.d\\.", "twice daily", "twice a day")
            .add("three times daily", "tds", "t\\.d\\.s\\.", "three times (?:a day|daily)")
            .add("four times daily", "qds", "four times (?:a day|daily)")
            .add("at night", "nocte", "at night", "at bedtime")
            .add("in the morning", "mane", "in the morning")
            .add("as required", "prn", "as required", "when required")
            .add("weekly", "weekly", "every week", "once a week")
            .add("fortnightly", "fortnightly", "every (?:two|2) weeks", "2[- ]weekly")
            .add("every 3 weeks", "every (?:three|3) weeks", "3[- ]weekly")
            .add("monthly", "monthly", "every (?:four|4) weeks", "4[- ]weekly", "every month", "once a month")
            .add("3-monthly", "(?:3|three)[- ]monthly", "every (?:3|three) months");

    public static final Lexicon<String> ROUTES = new Lexicon<String>()
            .add("depot / LAI", "depot", "long[- ]acting injectable", "lai", "long[- ]acting injection")
            .add("intramuscular", "im", "intramuscular(?:ly)?")
            .add("oral", "oral(?:ly)?", "po", "by mouth", "tablets?", "orodispersible", "liquid", "velotab")
            .add("sublingual", "sublingual(?:ly)?");

    // ---------------------------------------------------------------- linking words
    /** Words that introduce a reason for a change ("stopped due to weight gain"). */
    public static final Lexicon<String> CAUSAL = new Lexicon<String>()
            .add("cause", "due to", "because of", "because", "secondary to", "owing to", "as a result of",
                    "following", "given", "in view of", "in light of", "caused", "causing", "resulting in", "led to");

    public static final Lexicon<String> PATIENT_CHOICE = new Lexicon<String>()
            .add("choice", "patient(?:'s)? (?:choice|preference|request)", "at (?:his|her|their) request",
                    "(?:he|she|they) (?:wished|wanted|asked|requested) to (?:stop|come off|switch)", "preferred to");

    /** Strong delimiters reduce the chance a cue is linked to a medication across them. */
    public static final Lexicon<String> STRONG_DELIMITERS = new Lexicon<String>()
            .add(";", ";", "but", "however", "although", "though", "whereas", "whilst", "while", "meanwhile");

    public static final Lexicon<String> WEAK_DELIMITERS = new Lexicon<String>()
            .add(",", ",", "and", "which", "who", "or", "then");
}
