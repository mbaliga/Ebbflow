"""A made-up record as a plain table: a watch and a phone counting the same walks, a pulse, and nights."""
import datetime, random
random.seed(4)
print("signal,start,end,value,device,kind")
today = datetime.date.today()
for i in range(120, -1, -1):
    d = today - datetime.timedelta(i); weekend = d.weekday() > 4
    for h, n in ((8, 2600), (13, 900), (18, 3400 if not weekend else 6200)):
        steps = int(n * random.uniform(.7, 1.3))
        if h == 13 and i % 3 == 0:  # the watch charges at noon
            print(f"steps,{d}T{h:02}:00,{d}T{h:02}:30,{steps},My phone,phone"); continue
        print(f"steps,{d}T{h:02}:00,{d}T{h:02}:30,{steps},My watch,watch"); print(f"steps,{d}T{h:02}:00,{d}T{h:02}:30,{int(steps * .92)},My phone,phone")
    for h in range(7, 23): print(f"hr,{d}T{h:02}:05,{d}T{h:02}:05,{random.randint(62, 88)},My watch,watch")
    bed = random.randint(0, 80); print(f"sleep,{d - datetime.timedelta(1)}T22:{30 + bed // 4:02},{d}T{6 + bed // 60:02}:{bed % 60:02},{420 + bed},My watch,watch")
    print(f"hr.resting,{d}T07:00,{d}T07:00,{random.randint(54, 61)},My watch,watch")
