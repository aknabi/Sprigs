"""Original inline drawings. Each coordinate system is 640 by 250."""
from html import escape

ink, dim, orange, paper, tint, green = '#30271e', '#665b4f', '#c4470d', '#fffdf8', '#f9dfc7', '#215c51'


def diagram(slug, caption):
    content = []
    draw = content.append
    def text(x, y, label, size=17, fill=ink, align='middle', weight=600):
        draw(f'<text x="{x}" y="{y}" text-anchor="{align}" font-size="{size}" fill="{fill}" font-weight="{weight}">{escape(label)}</text>')
    def rect(x, y, w, h, fill=paper, line=ink, r=7):
        draw(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}" stroke="{line}" stroke-width="1.6"/>')
    def dot(x, y, r=4, fill=orange):
        draw(f'<circle cx="{x}" cy="{y}" r="{r}" fill="{fill}"/>')
    def line(d, c=ink, dashed=False, arrow=False):
        extras = (' stroke-dasharray="6 6"' if dashed else '') + (' marker-end="url(#arr)"' if arrow else '')
        draw(f'<path d="{d}" fill="none" stroke="{c}" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"{extras}/>')
    def box(x, y, label, sub='', kind=0, w=156):
        tone = [ink, orange, green][kind]
        rect(x-w/2, y-29, w, 58, [paper,tint,green][kind], tone)
        text(x, y-(2 if sub else -6), label, 17, paper if kind==2 else ink)
        if sub: text(x,y+17,sub,14, paper if kind==2 else dim,weight=500)
    def flow(x, y, x2, y2, dashed=False):
        line(f'M{x} {y} L{x2} {y2}', orange, dashed, True)
    def triple(a,b,c,y=124):
        flow(180,y,226,y)
        flow(410,y,456,y)
        for i,v in enumerate([a,b,c]):box(90+230*i,y,*v,w=174)
    def person(x,y,name,initial):
        dot(x,y,28,orange)
        text(x,y+7,initial,22,paper)
        text(x,y+52,name,18)
    if slug=='push':
        triple(('Relay','Stores ciphertext'),('Gateway','Wake only',1),('Phone','Check locally',2),62)
        line('M550 91 V123 H166 V157',orange,False,True)
        line('M550 123 H475 V157',orange,False,True)
        box(166,188,'Keep silent','Default for hidden chats',0,251)
        box(475,188,'New message','Temporary · no badge',1,251)
    elif slug=='foundation':
        box(91,119,'Alex','Seals once',1,168)
        flow(176,119,226,119)
        box(316,119,'Relay','One transaction',0,174)
        line('M403 119 H426 V57 H458',orange,False,True)
        line('M426 119 V182 H458',orange,True,True)
        box(548,57,'Petra','Reads now',2,168)
        box(548,182,'Mina · owner','Reads later',0,168)
        text(210,205,'The owner can be offline',17,green)
    elif slug=='sprigs':
        person(72,113,'Petra','P')
        line('M101 113 H195 M195 39 V210',ink)
        for i,(name,status) in enumerate([('Main','Hello!'),('Drinks','2 unread'),('AI','1 unread'),('Jobs','Draft')]):
            y=39+i*57
            line(f'M195 {y} H252',ink)
            dot(195,y)
            rect(252,y-21,330,42,tint if i==3 else paper,orange if i==3 else ink)
            text(271,y+6,name,18,ink,'start')
            text(559,y+6,status,16,green if i!=3 else orange,'end')
    elif slug=='handles':
        text(320,35,'@petra',27,orange)
        line('M320 45 V70',orange,True,True)
        triple(('Directory','Name → key',0),('Verified key','Check proof',1),('Delivery card','Current route',2),111)
        line('M550 141 V172 H90 V141',green,True)
        text(320,199,'Check the public inbox policy',19,green)
        text(320,222,'Ask to connect  /  Send a request  /  Closed',15,dim)
    elif slug=='groups':
        line('M135 152 L301 55 M339 55 L505 152',green)
        rect(192,134,256,69,tint,orange,24)
        text(320,162,'Book club',20)
        text(320,184,'One shared group',15)
        line('M139 168 H192 M448 168 H501 M320 103 V134',orange,True)
        person(110,168,'Alex','A')
        person(530,168,'Sam','S')
        person(320,42,'Mina · owner','M')
        text(320,233,'No direct chat between Alex and Sam',15,green)
    elif slug=='privacy':
        for i,(name,n,c,result) in enumerate([('Main',1,orange,'Inbox + alert'),('Muted topic',2,green,'Inbox only'),('Hidden topic',4,dim,'No signal')]):
            y=51+70*i
            text(32,y+6,name,18,ink,'start')
            for j in range(n):dot(213+41*j,y,15,c)
            flow(382,y,424,y)
            box(521,y,result,kind=1 if i==0 else 0,w=177)
    elif slug=='encryption':
        triple(('Alex','Seal locally',1),('Relay','Store ciphertext',0),('Petra','Verify and save',2))
        rect(283,23,74,45,paper,orange)
        line('M285 26 L320 50 L355 26',orange)
        line('M550 154 V192 H90 V159',green,True,True)
        text(320,218,'Acknowledge after durable acceptance',16,green)
    elif slug=='devices':
        box(113,125,'Phone','Primary keys',2,175)
        line('M201 125 H255 V52 H319 M255 125 V194 H319',ink)
        for i,s in enumerate(['Picnic · text','Older messages','Hidden topics']):
            y=52+71*i
            line(f'M250 {y} H306',ink)
            box(384,y,s,kind=1 if i==0 else 0,w=163)
            if i: text(546,y+6,'Local only',16,dim)
        flow(467,52,498,52)
        box(562,52,'Browser','Up to 24 h',2,120)
    elif slug=='media':
        box(93,124,'Sender','File + key',1)
        box(547,124,'Recipient','Verify both',2)
        for y,title,sub in [(62,'Encrypted message','Private key for this file'),(187,'Media object','Encrypted file bytes')]:
            line(f'M172 124 H191 V{y} H216',orange,False,True)
            box(320,y,title,sub,0,202)
            line(f'M422 {y} H449 V124 H466',orange,False,True)
    elif slug=='platforms':
        for x,w in [(39,112),(203,396)]:
            rect(x,23,w,174,paper,ink,12)
            rect(x+8,31,w-16,157,'#f3ede3','none',6)
            col=x+10
            if w>120:
                for j,label in enumerate(['People','Topics']):
                    text(col+48,61,label,16)
                    for k in range(3):rect(col+10,77+30*k,75,18,tint if k==1 else paper,'none')
                    col+=100
            text(col+(x+w-col-10)/2,61,'Drinks',16)
            for k in range(3):
                rect(col+5+17*(k%2),77+29*k,x+w-col-38,19,tint if k%2 else paper,'none')
            rect(col+6,166,x+w-col-24,12,green,'none')
        text(95,227,'Compact',17)
        text(401,227,'Expanded window',17)
    elif slug=='relays':
        triple(('Phone A','Upload',1),('Go relay','Opaque mailbox',0),('Phone B','Collect',2),68)
        line('M28 129 H612',dim,True)
        text(32,162,'Private management',17,green,'start')
        line('M320 168 V101',orange,False,True)
        box(320,200,'Operator console','Access and limits',1,208)
    elif slug=='federation':
        box(320,39,'Signed directory','Keys and approved origins',0,235)
        line('M245 68 L188 105 M395 68 L452 105',dim,True)
        person(43,139,'Alex','A')
        person(597,139,'Petra','P')
        box(182,139,'Makers relay','Alex joins here',1,148)
        box(458,139,'Petra’s relay','Petra joins here',2,148)
        for left,right in [(73,105),(258,381),(535,565)]:
            flow(left,131,right,131)
            flow(right,147,left,147)
        text(320,116,'Sealed mail',15)
        text(320,174,'Receipts',15,dim)
        text(320,221,'Each phone connects only to its own relay.',17,green)
    elif slug=='resilience':
        box(115,60,'Petra’s relay','Paused by owner',1,184)
        box(115,184,'Bea’s relay','Allowed',2,184)
        line('M209 60 H286 M335 60 H401',dim,True)
        line('M300 48 l24 24 M324 48 l-24 24',orange)
        text(310,102,'Mail waits',15,orange)
        flow(211,184,401,184)
        text(307,168,'Mail arrives',15,green)
        rect(406,23,214,199,paper,dim)
        text(513,58,'Alex’s relay',20)
        text(513,86,'Local controls',16,dim)
        line('M430 112 H596',dim,True)
        text(513,153,'One home paused',16,orange)
        text(513,188,'Other chats open',16,green)
    elif slug=='directory':
        for i in range(5):
            x=55+46*i
            dot(x,45,16,green if i<3 else '#d3c9b9')
            text(x,51,str(i+1),16,paper if i<3 else ink)
        text(147,88,'3 of 5 custodians',16)
        flow(266,45,354,45)
        box(468,45,'Signed policy','Version 87',1,219)
        for x in [110,320,530]:
            line(f'M468 75 V116 H{x} V145',orange,False,True)
            box(x,179,['Mirror A','Mirror B','Offline file'][[110,320,530].index(x)],kind=2 if x==320 else 0)
        text(320,236,'Verify each copy against the stored root',15)
    elif slug=='lora':
        triple(('Phone A','BLE + radio',1),('Local relay','LoRa + Wi-Fi',2),('Phone B','Radio + BLE',1),76)
        for x in [202,432]:
            for i in range(3):
                line(f'M{x-9+i*9} 57 q-9 -10 0 -21',green)
        line('M320 106 V145 H443 V175',orange,True,True)
        box(443,207,'Internet relay','Only if authorized',0,201)
        text(40,181,'Bridge off by default',18,orange,'start')
        text(40,207,'Local traffic stays local',15,dim,'start')
    elif slug=='esp32':
        for i,(name,label) in enumerate([('Network interface','Wi-Fi or external radio'),('Access control','Verify permissions'),('Mailbox index','Tested on a host'),('Persistent storage','Power-loss recovery')]):
            y=19+i*55
            rect(40,y,560,45,green if i==2 else paper,green if i==2 else dim)
            text(58,y+29,name,17,paper if i==2 else ink,'start')
            text(582,y+29,label,16,paper if i==2 else dim,'end',500)
    elif slug=='hosting':
        text(26,35,'Monthly mailbox reads',18,ink,'start')
        for i,(n,num,width) in enumerate([('25','1.35 million',1),('100','5.40 million',4),('10,000','540 million',364)]):
            y=77+i*55
            text(93,y+6,n,17,ink,'end')
            rect(120,y-13,width,26,orange,orange,0)
            text(498,y+6,num,17,ink,'start')
        text(64,230,'Devices',14,dim)
        text(302,230,'Linear scale',14,dim)
    else:
        for i,(label,sub) in enumerate([('Source','Apache 2.0'),('Original papers','CC BY 4.0'),('Dependencies','Upstream terms')]):
            y=46+i*79
            box(129,y,label,sub,1 if i==1 else 0,206)
            line(f'M233 {y} H304 V125 H383',orange,False,True)
        box(498,125,'Independent fork','Code + credit + keys',2,215)
    return ('<svg class="drawing" viewBox="0 0 640 250" role="img" aria-labelledby="figure-title" xmlns="http://www.w3.org/2000/svg">'
        f'<title id="figure-title">{escape(caption)}</title><defs><marker id="arr" markerWidth="7" markerHeight="7" refX="5" refY="3" orient="auto"><path d="M0 0L6 3L0 6Z" fill="{orange}"/></marker></defs>'
        + ''.join(content) + '</svg>')
