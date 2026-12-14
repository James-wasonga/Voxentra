# Voxentra parser — synthetic corpus evaluation

Corpus: `core/language/src/test/resources/holdout.psv` — 45 labelled typed utterances (EN/SW/mixed).
Environment: JVM unit test (no speech recogniser). In-sample: corpus authored alongside the parser.

| Metric | Result |
|---|---|
| Intent accuracy | 95.6% (43/45) |
| All-slot exact match | 93.3% (42/45) |
| Slot accuracy: amount | 97.8% (44/45) |
| Slot accuracy: recipient | 95.6% (43/45) |
| Slot accuracy: till | 100.0% (45/45) |
| Slot accuracy: business | 100.0% (45/45) |
| Slot accuracy: account | 100.0% (45/45) |
| Rejection recall (ambiguous/invalid/secret detected) | 80.0% (4/5) |
| False rejections on valid rows | 0 |
| Fully correct rows | 88.9% (40/45) |

| Category | Fully correct |
|---|---|
| en | 90.9% (20/22) |
| mixed | 100.0% (7/7) |
| secret | 100.0% (1/1) |
| sw | 80.0% (12/15) |

## Failures
- #16 [en] "I meant Brian Otieno" -> intent=CORRECT amount=null recipient=null till=null biz=null acc=null issues=[]
- #18 [en] "send 300 to 0712 345" -> intent=SEND_MONEY amount=null recipient=null till=null biz=null acc=null issues=[AMBIGUOUS_AMOUNT]
- #23 [sw] "naomba utume mia nane kwa Mercy" -> intent=UNKNOWN amount=800 recipient=name:Mercy till=null biz=null acc=null issues=[]
- #30 [sw] "niongezee salio la simu ya mia moja" -> intent=BALANCE amount=100 recipient=null till=null biz=null acc=null issues=[]
- #34 [sw] "nilimaanisha Brian Otieno" -> intent=CORRECT amount=null recipient=null till=null biz=null acc=null issues=[]
