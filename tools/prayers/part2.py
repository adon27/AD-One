# -*- coding: utf-8 -*-
import json, os
from common import P, C

DRB = r"C:\Users\AdOn\Documents\AD ONE\app\src\main\assets\faith\bible\drb"


def drb(book, ch, a, b):
    chapters = json.load(open(os.path.join(DRB, book + ".json"), encoding="utf-8"))
    return [chapters[ch - 1][v - 1] for v in range(a, b + 1)]


GLORY = "Glory be to the Father, and to the Son, and to the Holy Spirit. As it was in the beginning, is now, and ever shall be, world without end. Amen."

# ---------------- CANTICLES ----------------
mag = drb("LUK", 1, 46, 55)
mag[0] = mag[0].replace("And Mary said: ", "")
P("magnificat", "canticles", "Magnificat (Song of Mary)", "മറിയത്തിന്റെ സ്തോത്രഗീതം",
  "\n".join(mag) + "\n\n" + GLORY, "",
  ("Luke 1:46-55 in the public-domain Douay-Rheims translation. Prayed at Evening Prayer in the Roman rite.",
   "ലൂക്കാ 1:46-55, ഡുവേ-റൈംസ് ഇംഗ്ലീഷ് പരിഭാഷയിൽനിന്ന്. മലയാളത്തിൽ ബൈബിളിൽനിന്നു വായിക്കാം."))

P("benedictus", "canticles", "Benedictus (Song of Zechariah)", "സഖറിയായുടെ സ്തോത്രഗീതം",
  "\n".join(drb("LUK", 1, 68, 79)) + "\n\n" + GLORY, "",
  ("Luke 1:68-79 in the public-domain Douay-Rheims translation. Prayed at Morning Prayer in the Roman rite.",
   "ലൂക്കാ 1:68-79, ഡുവേ-റൈംസ് ഇംഗ്ലീഷ് പരിഭാഷയിൽനിന്ന്. മലയാളത്തിൽ ബൈബിളിൽനിന്നു വായിക്കാം."))

P("te_deum", "canticles", "Te Deum", "തേ ദേവും (ദൈവമേ, ഞങ്ങൾ അങ്ങയെ സ്തുതിക്കുന്നു)",
  """O God, we praise Thee, and acknowledge Thee to be the supreme Lord.
Everlasting Father, all the earth doth worship Thee.
To Thee all the Angels, the Heavens and all angelic powers,
all the Cherubim and Seraphim, continuously cry:
Holy, Holy, Holy, Lord God of Hosts!
The heavens and the earth are filled with the majesty of Thy glory.
The glorious choir of the Apostles,
the wonderful company of Prophets,
the white-robed army of Martyrs, praise Thee.
Holy Church throughout the world acknowledges Thee:
the Father of infinite Majesty;
Thy adorable, true and only Son;
and the Holy Spirit, the Comforter.
O Christ, Thou art the King of glory!
Thou art the everlasting Son of the Father.
When Thou tookest it upon Thyself to deliver man,
Thou didst not disdain the Virgin's womb.
Having overcome the sting of death,
Thou opened the Kingdom of Heaven to all believers.
Thou sittest at the right hand of God in the glory of the Father.
We believe that Thou wilt come to be our Judge.
We, therefore, beg Thee to help Thy servants
whom Thou hast redeemed with Thy Precious Blood.
Let them be numbered with Thy Saints in everlasting glory.
Save Thy people, O Lord, and bless Thy inheritance!
Govern them, and raise them up forever.
Every day we thank Thee.
And we praise Thy Name forever, yea, forever and ever.
O Lord, deign to keep us from sin this day.
Have mercy on us, O Lord, have mercy on us.
Let Thy mercy, O Lord, be upon us, for we have hoped in Thee.
O Lord, in Thee I have put my trust; let me never be put to shame.""", "",
  ("An ancient Latin hymn of thanksgiving, given in an older public-domain English translation. Traditionally sung on occasions of thanksgiving, such as the last day of the year.",
   "പുരാതനമായ ഒരു ലത്തീൻ സ്തോത്രഗീതം. കൃതജ്ഞതാവസരങ്ങളിൽ, ഉദാഹരണത്തിന് വർഷത്തിന്റെ അവസാനദിവസം, പാടുന്നത് പതിവാണ്."))

# ---------------- MASS AND SACRAMENTS ----------------
P("examination_of_conscience", "mass_sacraments", "Examination of conscience (Ten Commandments)", "ആത്മശോധന (പത്തു കല്പനകൾ)",
  """Begin by asking the Holy Spirit for light. Go through the questions slowly and honestly, without fear: God already knows us and wants to heal us.

1. I am the Lord your God; you shall have no other gods before me.
Have I made time for God in prayer? Have I put money, success, people or my own plans before Him? Have I trusted in superstition or fortune-telling?

2. You shall not take the name of the Lord your God in vain.
Have I used God's name carelessly or in anger? Have I broken a promise made to God?

3. Remember to keep holy the Lord's Day.
Have I missed Holy Qurbana on Sunday or a day of obligation through my own fault? Have I kept Sunday as a day for God, rest and family?

4. Honour your father and your mother.
Have I been patient and respectful with my parents and elders, and cared for them in their need? As a parent, have I given my children time, example and faith?

5. You shall not kill.
Have I harmed anyone in body or spirit, by anger, hatred, violence or bitter words? Have I held on to resentment and refused to forgive? Have I neglected my own health or put others in danger?

6. You shall not commit adultery.
Have I been faithful in thought, word and deed? Have I treated others, or myself, as objects? Have I looked at what drags the heart down?

7. You shall not steal.
Have I taken or kept what is not mine, cheated in work or business, wasted what was entrusted to me, or failed to help the poor?

8. You shall not bear false witness against your neighbour.
Have I lied, gossiped, judged rashly, or damaged someone's good name? Have I kept the secrets entrusted to me?

9. You shall not covet your neighbour's wife.
Have I let impure desires take root in my heart, or envied the love and life of another?

10. You shall not covet your neighbour's goods.
Have I been jealous of what others have? Have I been greedy, ungrateful or never content?

End with an Act of Contrition, trusting in the mercy of God.""",
  """പരിശുദ്ധാത്മാവിന്റെ പ്രകാശത്തിനായി പ്രാർത്ഥിച്ചുകൊണ്ട് ആരംഭിക്കുക. ഭയമില്ലാതെ, സത്യസന്ധമായി, സാവധാനം ഓരോ ചോദ്യവും ചിന്തിക്കുക: ദൈവം നമ്മെ അറിയുന്നു; നമ്മെ സുഖപ്പെടുത്താൻ ആഗ്രഹിക്കുന്നു.

1. ഞാൻ നിന്റെ ദൈവമായ കർത്താവാകുന്നു; ഞാനല്ലാതെ വേറെ ദൈവം നിനക്കുണ്ടാകരുത്.
പ്രാർത്ഥനയ്ക്കായി ഞാൻ സമയം കണ്ടെത്തിയോ? പണം, വിജയം, മനുഷ്യർ, എന്റെ പദ്ധതികൾ എന്നിവയെ ദൈവത്തിനു മുകളിൽ വച്ചോ? അന്ധവിശ്വാസങ്ങളിലും ഭാവിപ്രവചനത്തിലും ആശ്രയിച്ചോ?

2. നിന്റെ ദൈവമായ കർത്താവിന്റെ നാമം വൃഥാ ഉപയോഗിക്കരുത്.
ദൈവനാമം അശ്രദ്ധമായോ ദേഷ്യത്തിലോ ഉപയോഗിച്ചോ? ദൈവത്തോടു ചെയ്ത വാഗ്ദാനം ലംഘിച്ചോ?

3. കർത്താവിന്റെ ദിവസം പരിശുദ്ധമായി ആചരിക്കുക.
എന്റെ അശ്രദ്ധകൊണ്ട് ഞായറാഴ്ചയോ കടമുള്ള ദിവസങ്ങളിലോ വിശുദ്ധ കുർബാന മുടക്കിയോ? ഞായറാഴ്ച ദൈവത്തിനും വിശ്രമത്തിനും കുടുംബത്തിനുമുള്ള ദിവസമായി ആചരിച്ചോ?

4. മാതാപിതാക്കളെ ബഹുമാനിക്കുക.
മാതാപിതാക്കളോടും മുതിർന്നവരോടും ക്ഷമയോടും ബഹുമാനത്തോടും പെരുമാറിയോ? അവരുടെ ആവശ്യങ്ങളിൽ അവരെ പരിചരിച്ചോ? മാതാപിതാക്കളെന്ന നിലയിൽ മക്കൾക്ക് സമയവും നല്ല മാതൃകയും വിശ്വാസവും നൽകിയോ?

5. കൊല്ലരുത്.
ദേഷ്യം, വെറുപ്പ്, അക്രമം, കയ്പുള്ള വാക്കുകൾ എന്നിവയാൽ ആരെയെങ്കിലും ശരീരത്തിലോ മനസ്സിലോ മുറിവേൽപ്പിച്ചോ? പക വച്ചുപുലർത്തി ക്ഷമിക്കാതിരുന്നോ? എന്റെ ആരോഗ്യം അവഗണിക്കുകയോ മറ്റുള്ളവരെ അപകടത്തിലാക്കുകയോ ചെയ്തോ?

6. വ്യഭിചാരം ചെയ്യരുത്.
ചിന്തയിലും വാക്കിലും പ്രവൃത്തിയിലും വിശ്വസ്തനായിരുന്നോ? മറ്റുള്ളവരെയോ എന്നെത്തന്നെയോ വെറും വസ്തുക്കളായി കണ്ടോ? ഹൃദയത്തെ മലിനമാക്കുന്നവ കണ്ടോ?

7. മോഷ്ടിക്കരുത്.
എന്റേതല്ലാത്തത് എടുക്കുകയോ സൂക്ഷിക്കുകയോ ചെയ്തോ? ജോലിയിലോ കച്ചവടത്തിലോ വഞ്ചിച്ചോ? എന്നെ ഏല്പിച്ചവ പാഴാക്കിയോ? ദരിദ്രരെ സഹായിക്കാതിരുന്നോ?

8. കള്ളസാക്ഷി പറയരുത്.
കള്ളം പറയുകയോ പരദൂഷണം പറയുകയോ അന്യായമായി വിധിക്കുകയോ ആരുടെയെങ്കിലും സൽപ്പേരു നശിപ്പിക്കുകയോ ചെയ്തോ? എന്നെ വിശ്വസിച്ചേല്പിച്ച രഹസ്യങ്ങൾ സൂക്ഷിച്ചോ?

9. അന്യന്റെ ഭാര്യയെ മോഹിക്കരുത്.
അശുദ്ധമായ ആഗ്രഹങ്ങൾ ഹൃദയത്തിൽ വളരാൻ അനുവദിച്ചോ? മറ്റൊരാളുടെ സ്നേഹബന്ധത്തെയും ജീവിതത്തെയും അസൂയയോടെ കണ്ടോ?

10. അന്യന്റെ വസ്തുക്കൾ മോഹിക്കരുത്.
മറ്റുള്ളവരുടെ സമ്പത്തിൽ അസൂയപ്പെട്ടോ? അത്യാഗ്രഹവും നന്ദികേടും അസംതൃപ്തിയും എന്നെ ഭരിച്ചോ?

ദൈവകരുണയിൽ ശരണപ്പെട്ട് മനസ്താപപ്രകരണം ചൊല്ലി അവസാനിപ്പിക്കുക.""",
  ("Composed for this app. The commandments are given in a simple form; the Catechism of the Catholic Church explains each one fully.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. കല്പനകൾ ലളിതമായ രൂപത്തിലാണ് നൽകിയിരിക്കുന്നത്; അവയുടെ പൂർണ്ണ വിശദീകരണം കത്തോലിക്കാസഭയുടെ മതബോധനഗ്രന്ഥത്തിലുണ്ട്."))

P("before_confession", "mass_sacraments", "Prayer before Confession", "കുമ്പസാരത്തിനു മുമ്പുള്ള പ്രാർത്ഥന",
  """Merciful Father, You run to meet every child who comes home. Send Your Holy Spirit to show me my sins as they truly are, without excuse and without despair. Give me true sorrow, the courage to confess humbly and honestly, and a firm will to begin again. Jesus, You did not come for the righteous but for sinners: I come to You. Mary, refuge of sinners, pray for me. Amen.""",
  """കരുണാനിധിയായ പിതാവേ, വീട്ടിലേക്കു മടങ്ങിവരുന്ന ഓരോ മകനെയും മകളെയും എതിരേൽക്കാൻ അങ്ങ് ഓടിയെത്തുന്നു. ഒഴികഴിവുകളും നിരാശയും കൂടാതെ എന്റെ പാപങ്ങളെ സത്യമായി കാണാൻ അങ്ങയുടെ പരിശുദ്ധാത്മാവിനെ അയയ്ക്കണമേ. യഥാർത്ഥ മനസ്താപവും, എളിമയോടും സത്യസന്ധതയോടുംകൂടെ കുമ്പസാരിക്കാനുള്ള ധൈര്യവും, വീണ്ടും തുടങ്ങാനുള്ള ഉറച്ച തീരുമാനവും എനിക്കു നൽകണമേ. ഈശോയേ, നീതിമാന്മാരെയല്ല, പാപികളെ വിളിക്കാനാണ് അങ്ങു വന്നത്: ഞാൻ അങ്ങയുടെ അടുക്കൽ വരുന്നു. പാപികളുടെ സങ്കേതമായ മറിയമേ, എനിക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.""",
  C)

P("after_confession", "mass_sacraments", "Prayer after Confession", "കുമ്പസാരത്തിനു ശേഷമുള്ള പ്രാർത്ഥന",
  """Thank You, Lord Jesus, for Your forgiveness and for the peace You have given me. You have made me clean and set me free. Help me to do my penance with a willing heart, to avoid the occasions of sin, and to forgive others as You have forgiven me. Keep me close to You until the day I see Your face. Amen.""",
  """കർത്താവായ ഈശോയേ, അങ്ങു നൽകിയ പാപമോചനത്തിനും സമാധാനത്തിനും നന്ദി. അങ്ങ് എന്നെ ശുദ്ധീകരിച്ച് സ്വതന്ത്രനാക്കി. സന്മനസ്സോടെ പ്രായശ്ചിത്തം ചെയ്യാനും പാപസാഹചര്യങ്ങൾ ഒഴിവാക്കാനും, അങ്ങ് എന്നോടു ക്ഷമിച്ചതുപോലെ മറ്റുള്ളവരോടു ക്ഷമിക്കാനും എന്നെ സഹായിക്കണമേ. അങ്ങയുടെ മുഖം കാണുന്ന ദിവസംവരെ എന്നെ അങ്ങയോടു ചേർത്തുനിർത്തണമേ. ആമ്മേൻ.""",
  ("Composed for this app. Remember to do the penance given by the priest.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. വൈദികൻ നൽകിയ പ്രായശ്ചിത്തം ചെയ്യാൻ മറക്കരുത്."))

P("before_communion", "mass_sacraments", "Prayer before Holy Communion", "വിശുദ്ധ കുർബാന സ്വീകരണത്തിനു മുമ്പുള്ള പ്രാർത്ഥന",
  """Lord Jesus, I believe that You are truly present in the Holy Eucharist, Your Body and Blood given for me. I am not worthy to receive You, yet You want to come to me. Forgive my sins, quiet my heart, and make me ready to welcome You with faith and love.

Lord, I am not worthy that Thou shouldst enter under my roof; say but the word, and my soul shall be healed.""",
  """കർത്താവായ ഈശോയേ, എനിക്കുവേണ്ടി നൽകപ്പെട്ട അങ്ങയുടെ തിരുശ്ശരീരവും തിരുരക്തവുമായി അങ്ങ് വിശുദ്ധ കുർബാനയിൽ സത്യമായും സന്നിഹിതനാണെന്നു ഞാൻ വിശ്വസിക്കുന്നു. അങ്ങയെ സ്വീകരിക്കാൻ ഞാൻ യോഗ്യനല്ല; എങ്കിലും അങ്ങ് എന്റെ അടുക്കൽ വരാൻ ആഗ്രഹിക്കുന്നു. എന്റെ പാപങ്ങൾ ക്ഷമിക്കണമേ; എന്റെ ഹൃദയത്തെ ശാന്തമാക്കണമേ; വിശ്വാസത്തോടും സ്നേഹത്തോടുംകൂടെ അങ്ങയെ സ്വീകരിക്കാൻ എന്നെ ഒരുക്കണമേ. ആമ്മേൻ.""",
  ("Composed for this app. The last line follows the words of the centurion (Matthew 8:8). The Malayalam gives only the composed prayer.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. ഇംഗ്ലീഷിലെ അവസാനവരി ശതാധിപന്റെ വാക്കുകളാണ് (മത്തായി 8:8)."))

P("after_communion", "mass_sacraments", "Thanksgiving after Holy Communion", "വിശുദ്ധ കുർബാന സ്വീകരണത്തിനു ശേഷമുള്ള പ്രാർത്ഥന",
  """Lord Jesus, You have come to me. Thank You for this gift beyond all gifts. I adore You, I love You, and I give myself to You. Stay with me through this day: think in my mind, speak in my words, love in my heart. Let me carry You to my family and to everyone I meet. Amen.""",
  """കർത്താവായ ഈശോയേ, അങ്ങ് എന്നിലേക്കു വന്നിരിക്കുന്നു. എല്ലാ ദാനങ്ങളെയുംകാൾ ശ്രേഷ്ഠമായ ഈ ദാനത്തിനു നന്ദി. ഞാൻ അങ്ങയെ ആരാധിക്കുന്നു, സ്നേഹിക്കുന്നു, എന്നെത്തന്നെ അങ്ങേയ്ക്കു സമർപ്പിക്കുന്നു. ഈ ദിവസം മുഴുവൻ എന്നോടുകൂടെ ആയിരിക്കണമേ: എന്റെ ചിന്തകളിലും വാക്കുകളിലും ഹൃദയത്തിലും അങ്ങു വസിക്കണമേ. എന്റെ കുടുംബത്തിലേക്കും ഞാൻ കണ്ടുമുട്ടുന്ന എല്ലാവരിലേക്കും അങ്ങയെ കൊണ്ടുചെല്ലാൻ എന്നെ സഹായിക്കണമേ. ആമ്മേൻ.""",
  ("Composed for this app. The Anima Christi and the Prayer before a crucifix are also traditional prayers of thanksgiving after Communion.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. \"മിശിഹായുടെ ആത്മാവേ\" എന്ന പ്രാർത്ഥനയും കുർബാന സ്വീകരണത്തിനു ശേഷം ചൊല്ലുന്നതു പതിവാണ്."))

P("spiritual_communion", "mass_sacraments", "Act of Spiritual Communion", "ആത്മീയ ദിവ്യകാരുണ്യ സ്വീകരണം",
  "My Jesus, I believe that Thou art present in the Most Holy Sacrament. I love Thee above all things, and I desire to receive Thee into my soul. Since I cannot at this moment receive Thee sacramentally, come at least spiritually into my heart. I embrace Thee as if Thou wert already there, and unite myself wholly to Thee. Never permit me to be separated from Thee. Amen.",
  "",
  ("Traditionally attributed to Saint Alphonsus Liguori. For when one cannot receive Holy Communion.",
   "വിശുദ്ധ അൽഫോൻസ് ലിഗോരിയുടേതായി കരുതപ്പെടുന്നു. വിശുദ്ധ കുർബാന സ്വീകരിക്കാൻ കഴിയാത്തപ്പോൾ ചൊല്ലാം."))

# ---------------- STATIONS OF THE CROSS ----------------
STATIONS = [
    ("Jesus is condemned to death", "ഈശോ മരണത്തിനു വിധിക്കപ്പെടുന്നു",
     "Jesus stands silent before Pilate. He accepts an unjust sentence for my sake. Lord, when I am judged unfairly, keep me from bitterness.",
     "ഈശോ പീലാത്തോസിന്റെ മുമ്പിൽ മൗനമായി നിൽക്കുന്നു. എനിക്കുവേണ്ടി അന്യായമായ വിധി അവിടുന്നു സ്വീകരിക്കുന്നു. കർത്താവേ, അന്യായമായി വിധിക്കപ്പെടുമ്പോൾ കയ്പില്ലാതെ നിൽക്കാൻ എന്നെ സഹായിക്കണമേ."),
    ("Jesus takes up His Cross", "ഈശോ കുരിശു ചുമക്കുന്നു",
     "Jesus does not refuse the heavy wood. He embraces it out of love for us. Lord, help me to carry my own cross each day without complaint.",
     "ഭാരമുള്ള കുരിശ് ഈശോ നിരസിക്കുന്നില്ല; നമ്മോടുള്ള സ്നേഹത്താൽ അവിടുന്ന് അതിനെ സ്വീകരിക്കുന്നു. കർത്താവേ, പരാതികൂടാതെ എന്റെ അനുദിന കുരിശു ചുമക്കാൻ എന്നെ സഹായിക്കണമേ."),
    ("Jesus falls the first time", "ഈശോ ഒന്നാം പ്രാവശ്യം വീഴുന്നു",
     "Weak and wounded, Jesus falls. He knows what it is to be unable to go on. Lord, when I fall, help me to rise and trust You again.",
     "ക്ഷീണിതനും മുറിവേറ്റവനുമായ ഈശോ വീഴുന്നു. മുന്നോട്ടു പോകാനാവാത്ത അവസ്ഥ അവിടുന്ന് അറിയുന്നു. കർത്താവേ, ഞാൻ വീഴുമ്പോൾ എഴുന്നേറ്റ് വീണ്ടും അങ്ങയിൽ ആശ്രയിക്കാൻ എന്നെ സഹായിക്കണമേ."),
    ("Jesus meets His Mother", "ഈശോ തന്റെ അമ്മയെ കണ്ടുമുട്ടുന്നു",
     "Mary does not turn away from her Son's suffering. Their eyes meet in silent love. Mother, stay near me and my family in our sorrows.",
     "മകന്റെ സഹനത്തിൽനിന്നു മറിയം മുഖം തിരിക്കുന്നില്ല. മൗനസ്നേഹത്തിൽ അവരുടെ കണ്ണുകൾ കണ്ടുമുട്ടുന്നു. അമ്മേ, ഞങ്ങളുടെ ദുഃഖങ്ങളിൽ എന്നോടും എന്റെ കുടുംബത്തോടും ചേർന്നുനിൽക്കണമേ."),
    ("Simon of Cyrene helps Jesus carry the Cross", "കിറേനക്കാരൻ ശിമയോൻ ഈശോയെ സഹായിക്കുന്നു",
     "Simon is made to help, and in helping he meets Christ. Lord, open my eyes to those around me who carry heavy loads, and make me willing to help.",
     "നിർബന്ധത്താൽ സഹായിക്കാനെത്തിയ ശിമയോൻ ആ സഹായത്തിലൂടെ മിശിഹായെ കണ്ടുമുട്ടുന്നു. കർത്താവേ, ഭാരം ചുമക്കുന്ന എന്റെ ചുറ്റുമുള്ളവരെ കാണാനും സന്തോഷത്തോടെ സഹായിക്കാനും എന്റെ കണ്ണുകൾ തുറക്കണമേ."),
    ("Veronica wipes the face of Jesus", "വെറോനിക്ക ഈശോയുടെ മുഖം തുടയ്ക്കുന്നു",
     "A woman steps out of the crowd to offer a small kindness. Lord, let me not be afraid to show mercy, even when others look on.",
     "ആൾക്കൂട്ടത്തിൽനിന്ന് ഒരു സ്ത്രീ ചെറിയൊരു കാരുണ്യം കാണിക്കാൻ മുന്നോട്ടുവരുന്നു. കർത്താവേ, മറ്റുള്ളവർ നോക്കിനിൽക്കുമ്പോഴും കരുണ കാണിക്കാൻ എനിക്കു ഭയമില്ലാതാകണമേ."),
    ("Jesus falls the second time", "ഈശോ രണ്ടാം പ്രാവശ്യം വീഴുന്നു",
     "Jesus falls again under the same cross. Lord, when I keep falling into the same sins, do not let me lose heart. Your mercy is greater.",
     "അതേ കുരിശിനു കീഴിൽ ഈശോ വീണ്ടും വീഴുന്നു. കർത്താവേ, ഒരേ പാപങ്ങളിൽ ഞാൻ ആവർത്തിച്ചു വീഴുമ്പോൾ എന്നെ നിരാശനാകാൻ അനുവദിക്കരുതേ. അങ്ങയുടെ കരുണ അതിലും വലുതാണ്."),
    ("Jesus meets the women of Jerusalem", "ഈശോ ജറുസലേം സ്ത്രീകളെ ആശ്വസിപ്പിക്കുന്നു",
     "Even in His pain, Jesus turns to console others and calls them to conversion. Lord, turn my tears for You into a change of heart.",
     "സ്വന്തം വേദനയിലും ഈശോ മറ്റുള്ളവരെ ആശ്വസിപ്പിക്കുകയും മാനസാന്തരത്തിലേക്കു വിളിക്കുകയും ചെയ്യുന്നു. കർത്താവേ, എന്റെ കണ്ണീർ ഹൃദയപരിവർത്തനമായി മാറട്ടെ."),
    ("Jesus falls the third time", "ഈശോ മൂന്നാം പ്രാവശ്യം വീഴുന്നു",
     "Close to the end of His strength, Jesus falls once more, and still He rises. Lord, give strength to all who feel they cannot go on.",
     "ശക്തി ക്ഷയിച്ച ഈശോ വീണ്ടും വീഴുന്നു; എങ്കിലും അവിടുന്ന് എഴുന്നേൽക്കുന്നു. കർത്താവേ, മുന്നോട്ടു പോകാൻ കഴിയില്ലെന്നു തോന്നുന്ന എല്ലാവർക്കും ശക്തി നൽകണമേ."),
    ("Jesus is stripped of His garments", "ഈശോയുടെ വസ്ത്രങ്ങൾ ഉരിഞ്ഞെടുക്കപ്പെടുന്നു",
     "Everything is taken from Jesus, even His clothing and His dignity before others. Lord, free me from clinging to things, and teach me to respect the dignity of every person.",
     "ഈശോയിൽനിന്ന് എല്ലാം എടുക്കപ്പെടുന്നു, വസ്ത്രവും മറ്റുള്ളവരുടെ മുമ്പിലുള്ള മാന്യതയും. കർത്താവേ, വസ്തുക്കളോടുള്ള ആസക്തിയിൽനിന്ന് എന്നെ മോചിപ്പിക്കണമേ; ഓരോ മനുഷ്യന്റെയും മഹത്വം മാനിക്കാൻ എന്നെ പഠിപ്പിക്കണമേ."),
    ("Jesus is nailed to the Cross", "ഈശോ കുരിശിൽ തറയ്ക്കപ്പെടുന്നു",
     "The hands that healed and blessed are pierced with nails. Jesus prays for those who hurt Him. Lord, teach me to forgive.",
     "സുഖപ്പെടുത്തുകയും ആശീർവദിക്കുകയും ചെയ്ത കരങ്ങൾ ആണികളാൽ തുളയ്ക്കപ്പെടുന്നു. തന്നെ വേദനിപ്പിക്കുന്നവർക്കുവേണ്ടി ഈശോ പ്രാർത്ഥിക്കുന്നു. കർത്താവേ, ക്ഷമിക്കാൻ എന്നെ പഠിപ്പിക്കണമേ."),
    ("Jesus dies on the Cross", "ഈശോ കുരിശിൽ മരിക്കുന്നു",
     "Jesus gives His spirit into the Father's hands. Love has gone to the very end. Lord, may I never forget the price of my salvation. (Pause for a moment of silence.)",
     "ഈശോ തന്റെ ആത്മാവിനെ പിതാവിന്റെ കരങ്ങളിൽ സമർപ്പിക്കുന്നു. സ്നേഹം അതിന്റെ അവസാനംവരെ എത്തിയിരിക്കുന്നു. കർത്താവേ, എന്റെ രക്ഷയുടെ വില ഞാൻ ഒരിക്കലും മറക്കാതിരിക്കട്ടെ. (അല്പസമയം മൗനമായി പ്രാർത്ഥിക്കുക.)"),
    ("Jesus is taken down from the Cross", "ഈശോയുടെ ശരീരം കുരിശിൽനിന്ന് ഇറക്കുന്നു",
     "The body of Jesus is laid in the arms of His Mother. Mary, comfort all who grieve the death of someone they love.",
     "ഈശോയുടെ ശരീരം അമ്മയുടെ കരങ്ങളിൽ കിടത്തപ്പെടുന്നു. മറിയമേ, പ്രിയപ്പെട്ടവരുടെ മരണത്തിൽ ദുഃഖിക്കുന്ന എല്ലാവരെയും ആശ്വസിപ്പിക്കണമേ."),
    ("Jesus is laid in the tomb", "ഈശോയെ കല്ലറയിൽ സംസ്കരിക്കുന്നു",
     "The stone is rolled across the tomb, and all is quiet. Yet this silence waits for Easter. Lord, in every darkness let me wait in hope for Your light.",
     "കല്ലറയുടെ വാതിൽക്കൽ കല്ലുരുട്ടിവയ്ക്കപ്പെടുന്നു; എല്ലാം നിശ്ശബ്ദമാകുന്നു. എങ്കിലും ഈ നിശ്ശബ്ദത ഉയിർപ്പിനായി കാത്തിരിക്കുന്നു. കർത്താവേ, ഏത് അന്ധകാരത്തിലും അങ്ങയുടെ പ്രകാശത്തിനായി പ്രത്യാശയോടെ കാത്തിരിക്കാൻ എന്നെ സഹായിക്കണമേ."),
]
ORD_ML = ["ഒന്നാം", "രണ്ടാം", "മൂന്നാം", "നാലാം", "അഞ്ചാം", "ആറാം", "ഏഴാം", "എട്ടാം", "ഒമ്പതാം", "പത്താം", "പതിനൊന്നാം", "പന്ത്രണ്ടാം", "പതിമൂന്നാം", "പതിനാലാം"]
en_parts = ["Begin with the Sign of the Cross and an Act of Contrition. At each station, say the versicle, read the meditation, and pray an Our Father, a Hail Mary and a Glory Be.",
            "V. We adore Thee, O Christ, and we bless Thee.\nR. Because by Thy holy Cross Thou hast redeemed the world."]
ml_parts = ["കുരിശടയാളം വരച്ച് മനസ്താപപ്രകരണം ചൊല്ലി ആരംഭിക്കുക. ഓരോ സ്ഥലത്തും ഇടവകയിൽ പതിവുള്ള പ്രതിവചനം ചൊല്ലി, ധ്യാനം വായിച്ച്, ഒരു സ്വർഗ്ഗസ്ഥനായ പിതാവേ, ഒരു നന്മ നിറഞ്ഞ മറിയമേ, ഒരു ത്രിത്വസ്തുതി എന്നിവ ചൊല്ലുക."]
for i, (te, tm, me, mm) in enumerate(STATIONS):
    en_parts.append("%d. %s\nV. We adore Thee, O Christ, and we bless Thee.\nR. Because by Thy holy Cross Thou hast redeemed the world.\n%s\nOur Father... Hail Mary... Glory be..." % (i + 1, te, me))
    ml_parts.append("%s സ്ഥലം: %s\n%s\nസ്വർഗ്ഗസ്ഥനായ പിതാവേ... നന്മ നിറഞ്ഞ മറിയമേ... ത്രിത്വസ്തുതി..." % (ORD_ML[i], tm, mm))
en_parts.append("Closing prayer\nLord Jesus, thank You for walking the way of the Cross for us. May Your suffering not be wasted on me. Unite my small sufferings to Yours, and bring me with You to the joy of the Resurrection. Amen.")
ml_parts.append("സമാപനപ്രാർത്ഥന\nകർത്താവായ ഈശോയേ, ഞങ്ങൾക്കുവേണ്ടി കുരിശിന്റെ വഴി നടന്നതിനു നന്ദി. അങ്ങയുടെ സഹനം എന്നിൽ വ്യർത്ഥമാകാതിരിക്കട്ടെ. എന്റെ ചെറിയ സഹനങ്ങളെ അങ്ങയുടേതിനോടു ചേർത്ത് ഉയിർപ്പിന്റെ സന്തോഷത്തിലേക്ക് എന്നെ നയിക്കണമേ. ആമ്മേൻ.")
# the opening versicle is shown once only in the station loop
del en_parts[1]
P("stations_of_the_cross", "stations", "Stations of the Cross", "കുരിശിന്റെ വഴി",
  "\n\n".join(en_parts), "\n\n".join(ml_parts),
  ("The fourteen traditional stations with the customary versicle; the short meditations and the closing prayer are composed for this app. The Malayalam leaves out the versicle: use the wording customary in your parish. Kerala parishes also use their own well-known Malayalam Way of the Cross.",
   "പരമ്പരാഗതമായ പതിനാലു സ്ഥലങ്ങൾ. ധ്യാനങ്ങളും സമാപനപ്രാർത്ഥനയും ഈ ആപ്പിനുവേണ്ടി രചിച്ചതാണ്. ഓരോ സ്ഥലത്തെയും പ്രതിവചനം ഇവിടെ ചേർത്തിട്ടില്ല; ഇടവകയിൽ പതിവുള്ള രൂപം ഉപയോഗിക്കുക. ഇടവകകളിൽ ഉപയോഗിക്കുന്ന പ്രസിദ്ധമായ മലയാളം കുരിശിന്റെ വഴിയും ചൊല്ലാവുന്നതാണ്."))

# ---------------- LITANIES ----------------
LORD_MERCY = """Lord, have mercy. Lord, have mercy.
Christ, have mercy. Christ, have mercy.
Lord, have mercy. Lord, have mercy.
Christ, hear us. Christ, graciously hear us.
God the Father of heaven, have mercy on us.
God the Son, Redeemer of the world, have mercy on us.
God the Holy Spirit, have mercy on us.
Holy Trinity, one God, have mercy on us."""
LAMB = """Lamb of God, who takest away the sins of the world, spare us, O Lord.
Lamb of God, who takest away the sins of the world, graciously hear us, O Lord.
Lamb of God, who takest away the sins of the world, have mercy on us."""

loreto = ["Holy Mary", "Holy Mother of God", "Holy Virgin of virgins", "Mother of Christ", "Mother of the Church", "Mother of mercy",
          "Mother of divine grace", "Mother of hope", "Mother most pure", "Mother most chaste", "Mother inviolate", "Mother undefiled",
          "Mother most amiable", "Mother most admirable", "Mother of good counsel", "Mother of our Creator", "Mother of our Saviour",
          "Virgin most prudent", "Virgin most venerable", "Virgin most renowned", "Virgin most powerful", "Virgin most merciful",
          "Virgin most faithful", "Mirror of justice", "Seat of wisdom", "Cause of our joy", "Spiritual vessel", "Vessel of honour",
          "Singular vessel of devotion", "Mystical rose", "Tower of David", "Tower of ivory", "House of gold", "Ark of the covenant",
          "Gate of heaven", "Morning star", "Health of the sick", "Refuge of sinners", "Solace of migrants", "Comfort of the afflicted",
          "Help of Christians", "Queen of Angels", "Queen of Patriarchs", "Queen of Prophets", "Queen of Apostles", "Queen of Martyrs",
          "Queen of Confessors", "Queen of Virgins", "Queen of all Saints", "Queen conceived without original sin",
          "Queen assumed into heaven", "Queen of the most holy Rosary", "Queen of families", "Queen of peace"]
P("litany_loreto", "litanies", "Litany of the Blessed Virgin Mary (Loreto)", "പരിശുദ്ധ കന്യകാമറിയത്തിന്റെ ലുത്തിനിയ",
  LORD_MERCY + "\n\n" + "\n".join(x + ", pray for us." for x in loreto) + "\n\n" + LAMB + """

V. Pray for us, O holy Mother of God.
R. That we may be made worthy of the promises of Christ.

Let us pray.
Grant, we beseech Thee, O Lord God, that we Thy servants may enjoy perpetual health of mind and body; and by the glorious intercession of the Blessed Mary, ever Virgin, be delivered from present sorrow and obtain eternal joy. Through Christ our Lord. Amen.""", "",
  ("Traditional English wording, including the invocations added by recent Popes (Mother of the Church, Mother of mercy, Mother of hope, Solace of migrants, Queen of families). Often prayed after the Rosary.",
   "ജപമാലയ്ക്കു ശേഷം ചൊല്ലുന്നതു പതിവാണ്. മലയാളത്തിൽ ഇടവകയിലെ പ്രാർത്ഥനപ്പുസ്തകത്തിലെ പാഠം ഉപയോഗിക്കുക."))

sh = ["Son of the Eternal Father", "formed by the Holy Spirit in the womb of the Virgin Mother", "substantially united to the Word of God",
      "of infinite majesty", "sacred temple of God", "tabernacle of the Most High", "house of God and gate of heaven",
      "burning furnace of charity", "abode of justice and love", "full of goodness and love", "abyss of all virtues",
      "most worthy of all praise", "king and centre of all hearts", "in whom are all the treasures of wisdom and knowledge",
      "in whom dwells the fullness of divinity", "in whom the Father was well pleased", "of whose fullness we have all received",
      "desire of the everlasting hills", "patient and most merciful", "enriching all who invoke Thee", "fountain of life and holiness",
      "propitiation for our sins", "loaded down with opprobrium", "bruised for our offences", "obedient unto death",
      "pierced with a lance", "source of all consolation", "our life and resurrection", "our peace and reconciliation",
      "victim for our sins", "salvation of those who trust in Thee", "hope of those who die in Thee", "delight of all the saints"]
P("litany_sacred_heart", "litanies", "Litany of the Sacred Heart of Jesus", "ഈശോയുടെ തിരുഹൃദയത്തിന്റെ ലുത്തിനിയ",
  LORD_MERCY + "\n\n" + "\n".join("Heart of Jesus, %s, have mercy on us." % x for x in sh) + "\n\n" + LAMB + """

V. Jesus, meek and humble of heart.
R. Make our hearts like unto Thine.

Let us pray.
Almighty and everlasting God, look upon the Heart of Thy most beloved Son and upon the praises and satisfaction which He offers Thee in the name of sinners; and to those who implore Thy mercy, in Thy great goodness, grant forgiveness in the name of the same Jesus Christ, Thy Son, who liveth and reigneth with Thee for ever and ever. Amen.""", "",
  ("Traditional English wording. Especially prayed in June, the month of the Sacred Heart, and on First Fridays.",
   "തിരുഹൃദയമാസമായ ജൂണിലും ആദ്യവെള്ളിയാഴ്ചകളിലും പ്രത്യേകമായി ചൊല്ലുന്നു."))

saints = ["Holy Mary, Mother of God", "Saint Michael", "Holy Angels of God", "Saint John the Baptist", "Saint Joseph",
          "Saint Peter and Saint Paul", "Saint Andrew", "Saint John", "Saint Thomas", "Saint Mary Magdalene", "Saint Stephen",
          "Saint Ignatius of Antioch", "Saint Lawrence", "Saint Perpetua and Saint Felicity", "Saint Agnes", "Saint George",
          "Saint Gregory", "Saint Augustine", "Saint Athanasius", "Saint Basil", "Saint Ephrem", "Saint Martin", "Saint Benedict",
          "Saint Francis and Saint Dominic", "Saint Francis Xavier", "Saint John Vianney", "Saint Catherine of Siena",
          "Saint Teresa of Avila", "Saint Alphonsa", "Saint Kuriakose Elias Chavara", "Saint Euphrasia", "Saint Mariam Thresia",
          "All holy men and women, saints of God"]
P("litany_saints", "litanies", "Litany of the Saints (short form)", "വിശുദ്ധരുടെ ലുത്തിനിയ (ചുരുക്കം)",
  """Lord, have mercy. Lord, have mercy.
Christ, have mercy. Christ, have mercy.
Lord, have mercy. Lord, have mercy.

""" + "\n".join(x + ", pray for us." for x in saints) + """

Be merciful, spare us, O Lord.
Be merciful, graciously hear us, O Lord.
From all evil, O Lord, deliver us.
From all sin, O Lord, deliver us.
From everlasting death, O Lord, deliver us.
Through the mystery of Thy holy Incarnation, O Lord, deliver us.
Through Thy death and burial, O Lord, deliver us.
Through Thy holy Resurrection, O Lord, deliver us.
Through Thy admirable Ascension, O Lord, deliver us.
Through the coming of the Holy Spirit, the Paraclete, O Lord, deliver us.

We sinners, we beseech Thee, hear us.
That Thou wouldst spare us, we beseech Thee, hear us.
That Thou wouldst bring us to true repentance, we beseech Thee, hear us.
That Thou wouldst preserve our families and our Church in Thy holy service, we beseech Thee, hear us.

Jesus, Son of the living God, we beseech Thee, hear us.
Christ, hear us. Christ, graciously hear us.""", "",
  ("A shortened form of the traditional litany. The choice of saints, including the saints of Kerala, is made for this app.",
   "പരമ്പരാഗത ലുത്തിനിയയുടെ ചുരുക്കരൂപം. കേരളത്തിലെ വിശുദ്ധർ ഉൾപ്പെടെയുള്ള വിശുദ്ധരുടെ തിരഞ്ഞെടുപ്പ് ഈ ആപ്പിനുവേണ്ടി ചെയ്തതാണ്."))

# ---------------- SAINTS ----------------
P("st_joseph", "saints", "Prayer to Saint Joseph (To thee, O blessed Joseph)", "വിശുദ്ധ യൗസേപ്പിനോടുള്ള പ്രാർത്ഥന",
  "To thee, O blessed Joseph, do we come in our tribulation, and having implored the help of thy most holy Spouse, we confidently invoke thy patronage also. Through that charity which bound thee to the Immaculate Virgin Mother of God, and through the paternal love with which thou didst embrace the Child Jesus, we humbly beg thee graciously to regard the inheritance which Jesus Christ has purchased by His Blood, and with thy power and strength to aid us in our necessities.\nO most watchful guardian of the Holy Family, defend the chosen children of Jesus Christ; O most loving father, ward off from us every contagion of error and corrupting influence; O our most mighty protector, be kind to us, and from heaven assist us in our struggle with the power of darkness. As once thou didst rescue the Child Jesus from deadly peril, so now protect God's holy Church from the snares of the enemy and from all adversity. Shield each one of us by thy constant protection, so that, supported by thy example and thy aid, we may be able to live piously, to die holily, and to obtain eternal happiness in heaven. Amen.",
  "",
  ("From Pope Leo XIII's encyclical Quamquam pluries (1889). Customarily prayed in March, the month of Saint Joseph, and after the Rosary in October. Feast: 19 March.",
   "ലിയോ പതിമൂന്നാമൻ മാർപാപ്പ (1889). വിശുദ്ധ യൗസേപ്പിന്റെ മാസമായ മാർച്ചിൽ ചൊല്ലുന്നതു പതിവാണ്. തിരുനാൾ: മാർച്ച് 19."))

P("st_thomas", "saints", "Prayer to Saint Thomas the Apostle", "മാർ തോമാശ്ലീഹായോടുള്ള പ്രാർത്ഥന",
  """"My Lord and my God!" (John 20:28)

Saint Thomas, Apostle of India and our father in faith, you touched the wounds of the risen Lord and proclaimed Him your Lord and your God. Pray for us, that we may hold firmly to the faith you brought to our land, that our doubts may become deeper faith, and that we may be ready, as you were, to go with Jesus even to death. Pray for the Syro-Malabar Church and for all the Thomas Christians, that we may be one in faith and love. Amen.""",
  """"എന്റെ കർത്താവേ, എന്റെ ദൈവമേ!" (യോഹന്നാൻ 20:28)

ഭാരതത്തിന്റെ അപ്പസ്തോലനും വിശ്വാസത്തിൽ ഞങ്ങളുടെ പിതാവുമായ മാർ തോമാശ്ലീഹായേ, ഉയിർത്ത കർത്താവിന്റെ മുറിവുകൾ സ്പർശിച്ച് അവിടുത്തെ നിന്റെ കർത്താവും ദൈവവുമായി നീ ഏറ്റുപറഞ്ഞു. ഞങ്ങളുടെ നാട്ടിലേക്കു നീ കൊണ്ടുവന്ന വിശ്വാസത്തിൽ ഞങ്ങൾ ഉറച്ചുനിൽക്കാനും, ഞങ്ങളുടെ സംശയങ്ങൾ ആഴമുള്ള വിശ്വാസമായി മാറാനും, നിന്നെപ്പോലെ ഈശോയോടുകൂടെ മരണംവരെ പോകാൻ ഒരുങ്ങിയിരിക്കാനും ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. സീറോ മലബാർ സഭയും എല്ലാ മാർത്തോമ്മാ ക്രിസ്ത്യാനികളും വിശ്വാസത്തിലും സ്നേഹത്തിലും ഒന്നായിരിക്കാൻ പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.""",
  ("The opening words are the Apostle's own confession in the Gospel; the prayer is composed for this app. Feast (Dukrana): 3 July.",
   "ആദ്യവാക്യം സുവിശേഷത്തിലെ ശ്ലീഹായുടെ വിശ്വാസപ്രഖ്യാപനമാണ്; പ്രാർത്ഥന ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. ദുക്റാന തിരുനാൾ: ജൂലൈ 3."))

P("st_alphonsa", "saints", "Prayer to Saint Alphonsa", "വിശുദ്ധ അൽഫോൻസാമ്മയോടുള്ള പ്രാർത്ഥന",
  "Saint Alphonsa, you suffered much in body and spirit, and offered it all to Jesus with a quiet and joyful heart. Pray for us who are sick, in pain, or misunderstood, that we may bear our crosses with patience and love, and find in Jesus our strength and our peace. Amen.",
  "വിശുദ്ധ അൽഫോൻസാമ്മേ, ശരീരത്തിലും മനസ്സിലും നീ ഏറെ സഹിച്ചു; അതെല്ലാം ശാന്തവും സന്തോഷപൂർണ്ണവുമായ ഹൃദയത്തോടെ ഈശോയ്ക്കു സമർപ്പിച്ചു. രോഗികളും വേദനിക്കുന്നവരും തെറ്റിദ്ധരിക്കപ്പെട്ടവരുമായ ഞങ്ങൾ ക്ഷമയോടും സ്നേഹത്തോടുംകൂടെ ഞങ്ങളുടെ കുരിശുകൾ വഹിക്കാനും, ഈശോയിൽ ശക്തിയും സമാധാനവും കണ്ടെത്താനും ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. Saint Alphonsa of the Immaculate Conception (1910-1946), a Franciscan Clarist sister of Bharananganam, was the first woman of India to be canonised (2008). Feast: 28 July.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. ഭരണങ്ങാനത്തെ ക്ലാരിസ്റ്റ് സന്യാസിനിയായിരുന്ന വിശുദ്ധ അൽഫോൻസാ (1910-1946) ഭാരതത്തിൽനിന്നു വിശുദ്ധയായി പ്രഖ്യാപിക്കപ്പെട്ട ആദ്യ വനിതയാണ് (2008). തിരുനാൾ: ജൂലൈ 28."))

P("st_chavara", "saints", "Prayer to Saint Kuriakose Elias Chavara", "വിശുദ്ധ ചാവറയച്ചനോടുള്ള പ്രാർത്ഥന",
  "Saint Kuriakose Elias Chavara, you loved the Church of Kerala and served it with wisdom and zeal. You opened schools for all, renewed the life of families, and taught that a good family is a reflection of heaven. Pray for our families, that they may be places of prayer, love and learning, and pray for the Church, that it may be holy and united. Amen.",
  "വിശുദ്ധ ചാവറ കുര്യാക്കോസ് ഏലിയാസച്ചാ, കേരളസഭയെ സ്നേഹിച്ച് ജ്ഞാനത്തോടും തീക്ഷ്ണതയോടുംകൂടെ അങ്ങ് സേവിച്ചു. എല്ലാവർക്കുമായി പള്ളിക്കൂടങ്ങൾ തുറക്കുകയും കുടുംബങ്ങളുടെ ജീവിതം നവീകരിക്കുകയും ചെയ്തു. ഞങ്ങളുടെ കുടുംബങ്ങൾ പ്രാർത്ഥനയുടെയും സ്നേഹത്തിന്റെയും അറിവിന്റെയും ഇടങ്ങളാകാനും, സഭ വിശുദ്ധിയിലും ഐക്യത്തിലും വളരാനും ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. Saint Kuriakose Elias Chavara (1805-1871), priest, co-founder of the Carmelites of Mary Immaculate (CMI) and founder of the Congregation of the Mother of Carmel (CMC); canonised 2014. Feast: 3 January.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. വിശുദ്ധ ചാവറ കുര്യാക്കോസ് ഏലിയാസച്ചൻ (1805-1871): സി.എം.ഐ. സന്യാസസഭയുടെ സ്ഥാപകരിലൊരാളും സി.എം.സി. സന്യാസിനീസഭയുടെ സ്ഥാപകനും; 2014-ൽ വിശുദ്ധനായി പ്രഖ്യാപിക്കപ്പെട്ടു. തിരുനാൾ: ജനുവരി 3."))

P("st_mariam_thresia", "saints", "Prayer to Saint Mariam Thresia", "വിശുദ്ധ മറിയം ത്രേസ്യയോടുള്ള പ്രാർത്ഥന",
  "Saint Mariam Thresia, you went out to families in trouble, cared for the sick and the poor, and brought them the love of the Holy Family. Pray for families that are hurting or divided, that they may find healing, peace and the presence of Jesus, Mary and Joseph in their home. Amen.",
  "വിശുദ്ധ മറിയം ത്രേസ്യേ, ക്ലേശിക്കുന്ന കുടുംബങ്ങളിലേക്കു നീ ചെന്നു; രോഗികളെയും ദരിദ്രരെയും പരിചരിച്ച് തിരുക്കുടുംബത്തിന്റെ സ്നേഹം അവർക്കു പകർന്നു. മുറിവേറ്റതും ഭിന്നിച്ചതുമായ കുടുംബങ്ങൾക്കു സൗഖ്യവും സമാധാനവും ലഭിക്കാനും, ഈശോയും മറിയവും യൗസേപ്പും അവരുടെ ഭവനത്തിൽ വസിക്കാനും പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. Saint Mariam Thresia Chiramel Mankidiyan (1876-1926) founded the Congregation of the Holy Family; canonised 2019. Feast: 8 June.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. വിശുദ്ധ മറിയം ത്രേസ്യ ചിറമ്മൽ മങ്കിടിയാൻ (1876-1926) തിരുക്കുടുംബ സന്യാസിനീസഭയുടെ സ്ഥാപകയാണ്; 2019-ൽ വിശുദ്ധയായി പ്രഖ്യാപിക്കപ്പെട്ടു. തിരുനാൾ: ജൂൺ 8."))

P("st_euphrasia", "saints", "Prayer to Saint Euphrasia", "വിശുദ്ധ എവുപ്രാസ്യാമ്മയോടുള്ള പ്രാർത്ഥന",
  "Saint Euphrasia, praying mother, you spent long hours before the Blessed Sacrament and carried the needs of others to Jesus. Teach us to pray with love and perseverance, and pray for all who have asked us to remember them in prayer. Amen.",
  "പ്രാർത്ഥിക്കുന്ന അമ്മയായ വിശുദ്ധ എവുപ്രാസ്യാമ്മേ, ദിവ്യകാരുണ്യസന്നിധിയിൽ ഏറെ നേരം ചെലവഴിച്ച് മറ്റുള്ളവരുടെ ആവശ്യങ്ങൾ നീ ഈശോയുടെ പക്കൽ സമർപ്പിച്ചു. സ്നേഹത്തോടും സ്ഥിരോത്സാഹത്തോടുംകൂടെ പ്രാർത്ഥിക്കാൻ ഞങ്ങളെ പഠിപ്പിക്കണമേ. ഞങ്ങളുടെ പ്രാർത്ഥന ചോദിച്ച എല്ലാവർക്കുംവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. Saint Euphrasia of the Sacred Heart of Jesus (1877-1952), a sister of the Congregation of the Mother of Carmel, known as the praying mother; canonised 2014. Feast: 29 August.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. \"പ്രാർത്ഥിക്കുന്ന അമ്മ\" എന്നറിയപ്പെടുന്ന വിശുദ്ധ എവുപ്രാസ്യ (1877-1952) സി.എം.സി. സന്യാസിനിയായിരുന്നു; 2014-ൽ വിശുദ്ധയായി പ്രഖ്യാപിക്കപ്പെട്ടു. തിരുനാൾ: ഓഗസ്റ്റ് 29."))

P("st_george", "saints", "Prayer to Saint George", "വിശുദ്ധ ഗീവർഗീസിനോടുള്ള പ്രാർത്ഥന",
  "Saint George, faithful soldier of Christ, you gave your life rather than deny your faith. Pray for us, that we may have courage to stand firm against evil, to protect the weak, and to bear witness to Jesus without fear. Amen.",
  "ക്രിസ്തുവിന്റെ വിശ്വസ്ത പടയാളിയായ വിശുദ്ധ ഗീവർഗീസേ, വിശ്വാസം ത്യജിക്കുന്നതിനേക്കാൾ ജീവൻ നൽകാൻ നീ തയ്യാറായി. തിന്മയ്ക്കെതിരെ ഉറച്ചുനിൽക്കാനും ബലഹീനരെ സംരക്ഷിക്കാനും ഭയമില്ലാതെ ഈശോയ്ക്കു സാക്ഷ്യം വഹിക്കാനുമുള്ള ധൈര്യത്തിനായി ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. Saint George, martyr (died about 303), is patron of many churches in Kerala. Feast: 23 April.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. രക്തസാക്ഷിയായ വിശുദ്ധ ഗീവർഗീസ് കേരളത്തിലെ അനേകം ദേവാലയങ്ങളുടെ മദ്ധ്യസ്ഥനാണ്. തിരുനാൾ: ഏപ്രിൽ 23."))

# ---------------- FAMILY AND NEEDS ----------------
P("for_family", "family_needs", "Prayer for the family", "കുടുംബത്തിനുവേണ്ടിയുള്ള പ്രാർത്ഥന",
  "Lord Jesus, You lived in the home of Nazareth with Mary and Joseph. Bless our family. Make our home a place of prayer, kindness and forgiveness. Keep us together in love, help us to bear with one another, and protect each one of us, those who are near and those who are far away. Holy Family of Nazareth, pray for us. Amen.",
  "കർത്താവായ ഈശോയേ, നസ്രത്തിലെ ഭവനത്തിൽ മറിയത്തോടും യൗസേപ്പിനോടുംകൂടെ അങ്ങു ജീവിച്ചു. ഞങ്ങളുടെ കുടുംബത്തെ അനുഗ്രഹിക്കണമേ. ഞങ്ങളുടെ ഭവനം പ്രാർത്ഥനയുടെയും ദയയുടെയും ക്ഷമയുടെയും ഇടമാക്കണമേ. ഞങ്ങളെ സ്നേഹത്തിൽ ഒന്നിച്ചുനിർത്തണമേ; പരസ്പരം സഹിക്കാൻ ഞങ്ങളെ സഹായിക്കണമേ; അടുത്തുള്ളവരെയും അകലെയുള്ളവരെയും ഞങ്ങളിൽ ഓരോരുത്തരെയും കാത്തുകൊള്ളണമേ. നസ്രത്തിലെ തിരുക്കുടുംബമേ, ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  C)

P("for_parents", "family_needs", "Prayer for parents", "മാതാപിതാക്കൾക്കുവേണ്ടിയുള്ള പ്രാർത്ഥന",
  "Heavenly Father, thank You for my parents and for all they have given me. Reward their love and sacrifices. Give them health, peace and joy, strength in their old age, and comfort in their worries. Help me to honour them, to be patient with them, and to care for them as they cared for me. Amen.",
  "സ്വർഗ്ഗസ്ഥനായ പിതാവേ, എന്റെ മാതാപിതാക്കൾക്കും അവർ എനിക്കു നൽകിയ എല്ലാറ്റിനും നന്ദി. അവരുടെ സ്നേഹത്തിനും ത്യാഗങ്ങൾക്കും പ്രതിഫലം നൽകണമേ. അവർക്ക് ആരോഗ്യവും സമാധാനവും സന്തോഷവും, വാർദ്ധക്യത്തിൽ ശക്തിയും, ആകുലതകളിൽ ആശ്വാസവും നൽകണമേ. അവരെ ബഹുമാനിക്കാനും അവരോടു ക്ഷമയോടെ പെരുമാറാനും, അവർ എന്നെ പരിചരിച്ചതുപോലെ അവരെ പരിചരിക്കാനും എന്നെ സഹായിക്കണമേ. ആമ്മേൻ.",
  C)

P("for_children", "family_needs", "Prayer for children", "മക്കൾക്കുവേണ്ടിയുള്ള പ്രാർത്ഥന",
  "Loving Father, You have entrusted these children to us. Keep them safe in body and soul. Let them grow, like Jesus, in wisdom and grace before You and all people. Guard them from evil, give them good friends, and help them to find and follow the path You have chosen for them. Give us, their parents, patience, wisdom and a living faith to pass on. Amen.",
  "സ്നേഹനിധിയായ പിതാവേ, ഈ മക്കളെ അങ്ങ് ഞങ്ങളെ ഏല്പിച്ചിരിക്കുന്നു. ശരീരത്തിലും ആത്മാവിലും അവരെ സുരക്ഷിതരായി കാത്തുകൊള്ളണമേ. ഈശോയെപ്പോലെ ജ്ഞാനത്തിലും ദൈവത്തിന്റെയും മനുഷ്യരുടെയും പ്രീതിയിലും അവർ വളരട്ടെ. തിന്മയിൽനിന്ന് അവരെ സംരക്ഷിക്കണമേ; നല്ല സുഹൃത്തുക്കളെ നൽകണമേ; അങ്ങ് അവർക്കായി ഒരുക്കിയ വഴി കണ്ടെത്തി പിന്തുടരാൻ അവരെ സഹായിക്കണമേ. മാതാപിതാക്കളായ ഞങ്ങൾക്ക് ക്ഷമയും ജ്ഞാനവും, പകർന്നുനൽകാൻ ജീവനുള്ള വിശ്വാസവും നൽകണമേ. ആമ്മേൻ.",
  C)

P("for_work", "family_needs", "Prayer before work", "ജോലിക്കു മുമ്പുള്ള പ്രാർത്ഥന",
  "Lord, I offer You the work of this day. Help me to do it honestly and well, to be fair and kind to the people I work with, and to stay calm under pressure. Bless the work of my hands and let it serve my family and others. Saint Joseph the Worker, pray for me. Amen.",
  "കർത്താവേ, ഇന്നത്തെ ജോലി ഞാൻ അങ്ങേയ്ക്കു സമർപ്പിക്കുന്നു. അതു സത്യസന്ധമായും നന്നായും ചെയ്യാനും, കൂടെ ജോലി ചെയ്യുന്നവരോടു നീതിയോടും ദയയോടുംകൂടെ പെരുമാറാനും, സമ്മർദ്ദത്തിലും ശാന്തനായിരിക്കാനും എന്നെ സഹായിക്കണമേ. എന്റെ കൈകളുടെ അധ്വാനത്തെ അനുഗ്രഹിക്കണമേ; അത് എന്റെ കുടുംബത്തിനും മറ്റുള്ളവർക്കും പ്രയോജനപ്പെടട്ടെ. തൊഴിലാളിയായ വിശുദ്ധ യൗസേപ്പേ, എനിക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  C)

P("for_travel", "family_needs", "Prayer before a journey", "യാത്രയ്ക്കു മുമ്പുള്ള പ്രാർത്ഥന",
  "Lord, You walked the roads of Galilee with Your disciples. Go with me on this journey. Keep me and all who travel with me safe from accident and harm, give patience and care to those who drive, and bring us home in peace. Holy Angels, guard us on the way. Amen.",
  "കർത്താവേ, ശിഷ്യന്മാരോടുകൂടെ ഗലീലിയിലെ വഴികളിലൂടെ അങ്ങു നടന്നു. ഈ യാത്രയിൽ എന്നോടുകൂടെ ആയിരിക്കണമേ. എന്നെയും എന്നോടൊപ്പം യാത്ര ചെയ്യുന്ന എല്ലാവരെയും അപകടങ്ങളിൽനിന്നും ആപത്തുകളിൽനിന്നും കാത്തുകൊള്ളണമേ. വാഹനം ഓടിക്കുന്നവർക്കു ക്ഷമയും ശ്രദ്ധയും നൽകണമേ. ഞങ്ങളെ സമാധാനത്തോടെ തിരികെ വീട്ടിലെത്തിക്കണമേ. കാവൽമാലാഖമാരേ, വഴിയിൽ ഞങ്ങളെ സംരക്ഷിക്കണമേ. ആമ്മേൻ.",
  C)

P("for_the_sick", "family_needs", "Prayer for the sick", "രോഗികൾക്കുവേണ്ടിയുള്ള പ്രാർത്ഥന",
  "Lord Jesus, You healed the sick who came to You and had compassion on all who suffered. Look with love on (name) in this illness. If it is Your will, restore health of body and mind; in every case give strength, courage and peace. Bless the doctors, nurses and all who care for them. Mary, health of the sick, pray for us. Amen.",
  "കർത്താവായ ഈശോയേ, അങ്ങയുടെ അടുക്കൽ വന്ന രോഗികളെ അങ്ങു സുഖപ്പെടുത്തി; സഹിക്കുന്ന എല്ലാവരോടും അലിവു കാണിച്ചു. രോഗിയായിരിക്കുന്ന ഞങ്ങളുടെ പ്രിയപ്പെട്ട (പേര്) എന്ന വ്യക്തിയെ സ്നേഹത്തോടെ കടാക്ഷിക്കണമേ. അങ്ങയുടെ തിരുമനസ്സെങ്കിൽ ശരീരത്തിനും മനസ്സിനും സൗഖ്യം നൽകണമേ; എല്ലാ സാഹചര്യത്തിലും ശക്തിയും ധൈര്യവും സമാധാനവും നൽകണമേ. ഡോക്ടർമാരെയും നഴ്സുമാരെയും അവരെ പരിചരിക്കുന്ന എല്ലാവരെയും അനുഗ്രഹിക്കണമേ. രോഗികളുടെ ആരോഗ്യമായ മറിയമേ, ഞങ്ങൾക്കുവേണ്ടി പ്രാർത്ഥിക്കണമേ. ആമ്മേൻ.",
  ("Composed for this app. The Church also has the sacrament of the Anointing of the Sick: ask a priest.",
   "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്. രോഗീലേപനം എന്ന കൂദാശയ്ക്കായി വൈദികനെ സമീപിക്കുക."))

P("for_exams", "family_needs", "Prayer before studies and exams", "പഠനത്തിനും പരീക്ഷയ്ക്കും മുമ്പുള്ള പ്രാർത്ഥന",
  "Come, Holy Spirit, Spirit of wisdom. Clear my mind and calm my heart. Help me to remember what I have learned, to understand the questions, and to write honestly and well. Take away my fear. Whatever the result, let me trust that You are with me and that my worth is in Your love. Amen.",
  "ജ്ഞാനത്തിന്റെ ആത്മാവായ പരിശുദ്ധാത്മാവേ, വരണമേ. എന്റെ മനസ്സിനെ തെളിയിക്കുകയും ഹൃദയത്തെ ശാന്തമാക്കുകയും ചെയ്യണമേ. പഠിച്ചവ ഓർമ്മിക്കാനും ചോദ്യങ്ങൾ മനസ്സിലാക്കാനും സത്യസന്ധമായും നന്നായും എഴുതാനും എന്നെ സഹായിക്കണമേ. എന്റെ ഭയം നീക്കണമേ. ഫലം എന്തുതന്നെയായാലും അങ്ങ് എന്നോടുകൂടെയുണ്ടെന്നും എന്റെ വില അങ്ങയുടെ സ്നേഹത്തിലാണെന്നും വിശ്വസിക്കാൻ എനിക്കു കൃപ നൽകണമേ. ആമ്മേൻ.",
  C)

# ---------------- SYRO-MALABAR TRADITION ----------------
P("sm_greeting", "syro_malabar", "The Christian greeting (Praise be to Jesus Christ)", "ഈശോമിശിഹായ്ക്കു സ്തുതിയായിരിക്കട്ടെ",
  """Praise be to Jesus Christ!
Now and for ever. Amen.""",
  """ഈശോമിശിഹായ്ക്കു സ്തുതിയായിരിക്കട്ടെ!
ഇപ്പോഴും എപ്പോഴും സ്തുതിയായിരിക്കട്ടെ. ആമ്മേൻ.""",
  ("The customary greeting in Kerala Catholic homes, for example when children greet their parents and elders after family prayer, or when meeting a priest.",
   "കുടുംബപ്രാർത്ഥനയ്ക്കു ശേഷം മക്കൾ മാതാപിതാക്കളെയും മുതിർന്നവരെയും, വൈദികരെ കാണുമ്പോൾ വിശ്വാസികളും, അഭിവാദനം ചെയ്യുന്ന പതിവു രീതി."))

P("sm_family_prayer", "syro_malabar", "Evening family prayer (Kudumba Prarthana)", "കുടുംബപ്രാർത്ഥന",
  """In Syro-Malabar homes the family gathers every evening, usually before a lit oil lamp and the Mar Thoma Cross or a holy picture, for common prayer. A common order is:

1. Sign of the Cross and an opening hymn or prayer.
2. The Rosary, with the mysteries of the day.
3. The Litany of the Blessed Virgin Mary or another litany.
4. A reading from the Bible and a moment of silence.
5. Prayers for the family, for particular needs, and for the departed.
6. Act of Contrition and night prayer.
7. Children greet their parents and elders: "Praise be to Jesus Christ."

Families and parishes follow their own customs; the order above is a simple guide.""",
  """സീറോ മലബാർ ഭവനങ്ങളിൽ എല്ലാ സന്ധ്യയ്ക്കും കുടുംബാംഗങ്ങൾ, സാധാരണയായി കത്തിച്ച നിലവിളക്കിനും മാർത്തോമ്മാ സ്ലീവായ്ക്കും അല്ലെങ്കിൽ തിരുസ്വരൂപത്തിനും മുമ്പിൽ, ഒരുമിച്ചു പ്രാർത്ഥിക്കുന്നു. പതിവായ ഒരു ക്രമം:

1. കുരിശടയാളം, ആരംഭഗാനം അല്ലെങ്കിൽ പ്രാർത്ഥന.
2. അന്നത്തെ രഹസ്യങ്ങളോടെ ജപമാല.
3. മാതാവിന്റെ ലുത്തിനിയ അല്ലെങ്കിൽ മറ്റൊരു ലുത്തിനിയ.
4. ബൈബിൾ വായനയും അല്പസമയം മൗനവും.
5. കുടുംബത്തിനും പ്രത്യേക നിയോഗങ്ങൾക്കും മരിച്ചവർക്കുംവേണ്ടിയുള്ള പ്രാർത്ഥനകൾ.
6. മനസ്താപപ്രകരണവും രാത്രിപ്രാർത്ഥനയും.
7. മക്കൾ മാതാപിതാക്കളെയും മുതിർന്നവരെയും \"ഈശോമിശിഹായ്ക്കു സ്തുതിയായിരിക്കട്ടെ\" എന്ന് അഭിവാദനം ചെയ്യുന്നു.

കുടുംബങ്ങളും ഇടവകകളും അവരവരുടെ പതിവുകൾ പിന്തുടരുന്നു; മുകളിൽ നൽകിയിരിക്കുന്നത് ലളിതമായ ഒരു മാർഗ്ഗരേഖ മാത്രം.""",
  C)

P("sm_hours", "syro_malabar", "Prayer of the Hours (Ramsha, Lelya, Sapra)", "യാമപ്രാർത്ഥനകൾ (റംശാ, ലെലിയാ, സപ്രാ)",
  """The Syro-Malabar Church prays the Liturgy of the Hours in the East Syriac tradition. Its day begins in the evening, as in the Bible.

Ramsha: the evening prayer, offered at sunset with psalms, hymns and incense, thanking God for the day.
Lelya: the night prayer, a vigil of praise and watchfulness.
Sapra: the morning prayer, praising Christ the light who rises like the sun.

There are other Hours as well. The prayers follow the liturgical seasons of the Church year (such as Annunciation, Epiphany, the Great Fast, Resurrection, Apostles, Summer, Elijah-Cross, Moses and the Dedication of the Church).

The official texts are published by the Syro-Malabar Church in its prayer books; please pray them from those books or with your parish.""",
  """പൗരസ്ത്യ സുറിയാനി പാരമ്പര്യത്തിലാണ് സീറോ മലബാർ സഭ യാമപ്രാർത്ഥനകൾ ചൊല്ലുന്നത്. ബൈബിളിലെന്നപോലെ, സഭയുടെ ദിവസം സന്ധ്യയോടെ ആരംഭിക്കുന്നു.

റംശാ: സന്ധ്യാപ്രാർത്ഥന. സങ്കീർത്തനങ്ങളും ഗീതങ്ങളും ധൂപവുമായി, കടന്നുപോയ ദിവസത്തിനു ദൈവത്തിനു നന്ദി പറയുന്നു.
ലെലിയാ: രാത്രിപ്രാർത്ഥന. സ്തുതിയുടെയും ജാഗരണത്തിന്റെയും പ്രാർത്ഥന.
സപ്രാ: പ്രഭാതപ്രാർത്ഥന. സൂര്യനെപ്പോലെ ഉദിക്കുന്ന പ്രകാശമായ മിശിഹായെ സ്തുതിക്കുന്നു.

ഇവ കൂടാതെ മറ്റു യാമങ്ങളുമുണ്ട്. ആരാധനക്രമവത്സരത്തിലെ കാലങ്ങൾക്കനുസരിച്ച് പ്രാർത്ഥനകൾ മാറുന്നു.

ഔദ്യോഗിക പാഠങ്ങൾ സഭ പ്രസിദ്ധീകരിച്ചിട്ടുള്ള പ്രാർത്ഥനാഗ്രന്ഥങ്ങളിലുണ്ട്; അവയിൽനിന്നോ ഇടവകയോടൊപ്പമോ ചൊല്ലുക.""",
  ("An explanation, not the liturgical text, which is not reproduced here.",
   "ഇതൊരു വിശദീകരണം മാത്രമാണ്; ആരാധനക്രമ പാഠം ഇവിടെ ചേർത്തിട്ടില്ല."))

P("sm_qurbana", "syro_malabar", "The Holy Qurbana", "വിശുദ്ധ കുർബാന",
  """Qurbana is the Syriac word for "offering". The Holy Qurbana of the Syro-Malabar Church is the Eucharistic liturgy of the East Syriac tradition, received from the Church of the East and handed down among the Saint Thomas Christians of India.

Its central Eucharistic prayer (anaphora) is that of the Apostles Mar Addai and Mar Mari, one of the most ancient in Christianity. The anaphoras of Mar Theodore and Mar Nestorius are also used on certain days.

Some parts are well known to the faithful, such as the Trisagion ("Holy God, Holy Mighty One, Holy Immortal One, have mercy on us") and the hymn of praise "Lord of all" (Lakhu Mara).

The texts of the Qurbana are approved and published by the Synod of the Syro-Malabar Church; please use the official Qurbana book (Taksa) for them.""",
  """\"കുർബാന\" എന്ന സുറിയാനി വാക്കിന്റെ അർത്ഥം \"കാഴ്ച\" അഥവാ \"സമർപ്പണം\" എന്നാണ്. പൗരസ്ത്യ സുറിയാനി പാരമ്പര്യത്തിലുള്ള ദിവ്യബലിയാണ് സീറോ മലബാർ സഭയുടെ വിശുദ്ധ കുർബാന; ഭാരതത്തിലെ മാർത്തോമ്മാ ക്രിസ്ത്യാനികൾ തലമുറകളായി കൈമാറിവന്നതാണിത്.

ഇതിന്റെ കേന്ദ്രമായ കൂദാശക്രമം ശ്ലീഹന്മാരായ മാർ അദ്ദായിയുടെയും മാർ മാറിയുടെയും അനാഫൊറയാണ്; ക്രൈസ്തവലോകത്തിലെ ഏറ്റവും പുരാതനമായവയിലൊന്ന്. മാർ തെയദോറിന്റെയും മാർ നെസ്തോറിയസിന്റെയും അനാഫൊറകളും ചില ദിവസങ്ങളിൽ ഉപയോഗിക്കുന്നു.

വിശുദ്ധ കുർബാനയുടെ പാഠങ്ങൾ സീറോ മലബാർ സിനഡ് അംഗീകരിച്ചു പ്രസിദ്ധീകരിച്ചിട്ടുള്ളവയാണ്; അവയ്ക്ക് ഔദ്യോഗിക കുർബാനക്രമം (തക്സാ) ഉപയോഗിക്കുക.""",
  ("An explanation, not the liturgical text, which is not reproduced here.",
   "ഇതൊരു വിശദീകരണം മാത്രമാണ്; ആരാധനക്രമ പാഠം ഇവിടെ ചേർത്തിട്ടില്ല."))

P("sm_trisagion", "syro_malabar", "Trisagion (Holy God)", "ത്രൈശുദ്ധ കീർത്തനം",
  "Holy God, Holy Mighty One, Holy Immortal One, have mercy on us.",
  "",
  ("An ancient hymn sung three times in the Qurbana and the Hours of the Eastern Churches. It may also be prayed on its own. For the Malayalam, use the wording of the Qurbana book.",
   "പൗരസ്ത്യസഭകളുടെ കുർബാനയിലും യാമപ്രാർത്ഥനകളിലും മൂന്നു പ്രാവശ്യം പാടുന്ന പുരാതന കീർത്തനം. മലയാളം പാഠത്തിന് കുർബാനപ്പുസ്തകം ഉപയോഗിക്കുക."))

P("sm_mar_thoma_cross", "syro_malabar", "Before the Mar Thoma Cross", "മാർത്തോമ്മാ സ്ലീവായുടെ മുമ്പിൽ",
  """The Mar Thoma Cross (Mar Thoma Sleeva) is the ancient cross of the Saint Thomas Christians: a cross without a corpus, its arms ending in buds, rising from a lotus with the dove of the Holy Spirit above it. It proclaims the risen and glorious Christ, the victory of the Cross.

A short prayer:
Lord Jesus Christ, by Your holy Cross You conquered death and opened for us the way to life. As we look upon this glorious Cross, fill us with the hope of Your Resurrection and keep us faithful to the faith handed down from the Apostle Thomas. Amen.""",
  """മാർത്തോമ്മാ ക്രിസ്ത്യാനികളുടെ പുരാതനമായ സ്ലീവായാണ് മാർത്തോമ്മാ സ്ലീവാ: ക്രൂശിതരൂപമില്ലാത്ത, മൊട്ടുകളിൽ അവസാനിക്കുന്ന കരങ്ങളുള്ള, താമരയിൽനിന്ന് ഉയരുന്ന, മുകളിൽ പരിശുദ്ധാത്മാവിന്റെ പ്രാവുള്ള കുരിശ്. ഉയിർത്തെഴുന്നേറ്റ മഹത്വപൂർണ്ണനായ മിശിഹായെയും സ്ലീവായുടെ വിജയത്തെയും അതു പ്രഘോഷിക്കുന്നു.

ഒരു ചെറിയ പ്രാർത്ഥന:
കർത്താവായ ഈശോമിശിഹായേ, അങ്ങയുടെ വിശുദ്ധ സ്ലീവായാൽ അങ്ങു മരണത്തെ ജയിച്ച് ഞങ്ങൾക്കു ജീവന്റെ വഴി തുറന്നു. ഈ മഹത്വമുള്ള സ്ലീവായെ നോക്കുമ്പോൾ അങ്ങയുടെ ഉയിർപ്പിന്റെ പ്രത്യാശയാൽ ഞങ്ങളെ നിറയ്ക്കണമേ; മാർ തോമാശ്ലീഹായിൽനിന്നു ലഭിച്ച വിശ്വാസത്തിൽ ഞങ്ങളെ വിശ്വസ്തരായി കാത്തുകൊള്ളണമേ. ആമ്മേൻ.""",
  ("The explanation and the prayer are composed for this app.",
   "വിശദീകരണവും പ്രാർത്ഥനയും ഈ ആപ്പിനുവേണ്ടി രചിച്ചതാണ്."))
