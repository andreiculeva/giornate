# a backup with 3 years of work, long names, missing rates: for speed and multi-page PDFs
import json,random,datetime as D
random.seed(1); d0=D.date(2024,1,1); W=[];E=[];n=100
C=[dict(id=i+1,name=x,place=p,phone="",email="",vat="",notes="") for i,(x,p) in enumerate([("Bianchi Srl","Via Roma 5"),("Condominio Residenza Parco delle Rose, Amministrazione Studio Tecnico Associato Ferrari & Colombo","Corso Vittorio Emanuele II 145, Scala B, Interno 12, Torino"),("Àèìòù «Ñandú»","Città"),("D'Angelo & Figli","Via Po 1")])]
for k in range(1090):
    day=d0+D.timedelta(k)
    if day.weekday()==6: continue
    for _ in range(random.choice([1,1,2])):
        n+=1; c=random.choice(C); t=random.random()<.5
        w=dict(id=n,date=str(day),client=c["id"],place=c["place"],desc=random.choice(["Posa cavi","Montaggio quadro e collaudo dell'impianto con verifica di tutte le linee e sostituzione degli interruttori difettosi al secondo piano","", "Tinteggiatura"]),pause=60 if t else 0,minutes=480 if t else random.choice([60,90,240,450]),rate=2550)
        if t: w.update(start=480,end=1020)
        if n%50==0: w.pop("rate")
        W.append(w)
        if random.random()<.2: n+=1; E.append(dict(id=n,date=str(day),desc="Materiali vari",cents=random.randint(100,30000),work=w["id"],place=""))
print(json.dumps(dict(app="giornate",version=1,me=dict(rate=2000,name="Prova"),clients=C,works=W,expenses=E,nextId=n+1),ensure_ascii=False))
