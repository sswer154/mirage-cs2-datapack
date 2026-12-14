// Procedural 64x64 classic (four-pixel arm) skins for the Tidal Station cast.
// node tools/create-skins.cjs [output-directory] [optional-contact-sheet.png]
const fs = require('node:fs'), path = require('node:path'), zlib = require('node:zlib');
const out = process.argv[2] || path.join(__dirname, '../src/main/resources/assets/cs2coopmodels/textures/entity');
fs.mkdirSync(out, {recursive:true});
const u32 = n => {const b=Buffer.alloc(4); b.writeUInt32BE(n>>>0); return b};
function chunk(id, contents) {
    const body=Buffer.concat([Buffer.from(id),contents]);
    let crc=-1;
    for (const byte of body) {
        crc^=byte;
        for(let i=0;i<8;i++) crc=(crc>>>1)^((crc&1)?0xedb88320:0);
    }
    return Buffer.concat([u32(contents.length),body,u32(~crc)]);
}
function canvas(w=64,h=64) {
    const pixels=Buffer.alloc(4*w*h);
    return {
        put(x,y,c) {
            if(x<0||x>=w||y<0||y>=h) throw Error('pixel outside canvas');
            pixels.writeUInt32BE(c>>>0,4*(x+w*y));
        },
        get(x,y) {return pixels.readUInt32BE(4*(x+w*y))},
        fill(x,y,a,b,c) {for(let i=0;i<a;i++)for(let j=0;j<b;j++)this.put(x+i,y+j,c)},
        write(dest) {
            const data=Buffer.alloc(h*(4*w+1));
            for(let i=0;i<h;i++)pixels.copy(data,i*(4*w+1)+1,i*w*4,(i+1)*w*4);
            fs.writeFileSync(dest,Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),
                chunk('IHDR',Buffer.concat([u32(w),u32(h),Buffer.from([8,6,0,0,0])])),
                chunk('IDAT',zlib.deflateSync(data,{level:9})),chunk('IEND',Buffer.alloc(0))]));
        }
    };
}
const rgb = (n,delta=0) => {
    const channel = k => Math.max(0,Math.min(255,((n>>>k)&255)+delta));
    return ((channel(16)<<24)|(channel(8)<<16)|(channel(0)<<8)|255)>>>0;
};
// Dark seam, panel, lit edge, secondary cloth, accent, living glow.
// F silhouettes are drawn directly in the front face; M signs repeat on the back module.
const cast = {
    normal:['101f26 387370 79a18a 344653 e19240 ebff77',
        '##s+++ss/#sssss+s/sss#ssss/#..#s..#/.*x##x*./s#ss##s#/ss#..#ss/#ss##ss#',
        '#s#..#s#/..s##s../a..ss..a/aa....aa/#aa..aa#/..aaaa../#..aa..#/#......#'],
    quick:['170e19 442331 b44a43 191924 ff4029 ffac35',
        'aa.##.aa/#aa..aa#/.#aaaa#./##....##/.*x..x*./#.#aa#.#/a#....#a/.a#++#a.',
        '...a..../..a*a.../.a*a..../a****aa./..aa*a../...a*.../..a*..../..a.....'],
    heavy:['13191e 4e5862 87959c 2c3745 ff9f25 ffd761',
        '.++++++./++ssss++/as####sa/########/.******./#s.##.s#/ss.++.ss/#s.##.s#',
        'aaa..aaa/aa..aaa./a..aaa../..aaa..a/.aaa..aa/aaa..aaa/aa..aaa./a..aaa..'],
    elite:['0d1624 263e62 849dc5 161e36 c5edff 41a2ff',
        '.++aa++./+ss**ss+/sss##sss/#......#/**x..x**/s#a**a#s/.s#++#s./#.a##a.#',
        '#..aa..#/..a**a../.a*..*a./a*.++.*a/a*.++.*a/.a*..*a./..a**a../#..aa..#'],
    boss:['110e22 393354 9c8fc4 1d1b35 ff9b39 ffd75a',
        'a#++++#a/aa#ss#aa/+aa##aa+/##.**.##/**x**x**/s.aaaa.s/+s.++.s+/#a#ss#a#',
        '..aaaa../.a****a./a**xx**a/a*x..x*a/a*x..x*a/a**xx**a/.a****a./..aaaa..'],
    shade:['080918 191831 474170 0f1226 843653 d62247',
        '#..++..#/##.ss.##/#.s..s.#/.#....#./..*..*../#......#/.#....#./#..##..#',
        '....a.../...a..../..a..a../.a..a.../a..a..a./..a..a../....a.../...a....'],
    screamer:['261020 923243 e49577 401d38 ff4247 ff6952',
        '+sss#++s/s#sssss+/.*.#..*./s#+aa+#s/+a....a+/a.#**#.a/a.#xx#.a/+a....a+',
        'aa....aa/.aa..aa./a.a**a.a/.*a..a*./.*a..a*./a.a**a.a/.aa..aa./aa....aa'],
    healer:['132b32 d6dece f5fff1 34575b 139975 4effac',
        '++s**s++/+s****s+/sssaasss/#......#/.**..**./a#++++#a/+a+ss+a+/sa+##+as',
        'aaa..aaa/aa.**.aa/a..**..a/.******./.******./a..**..a/aa.**.aa/aaa..aaa'],
    splitter:['1e2515 647137 c0c464 384833 c0e412 dcff52',
        '#a++ss##/a*s#sa+s/s+ss#*ss/#..#.ss#/.x*..*x./#s#++#s#/sa#..#sa/#aa..aa#',
        '.a....a./a*a..a*a/*x*aa*x*/a*assa*a/.a.##.a./a*a..a*a/*x*..*x*/.a....a.'],
    spore:['092138 175970 4094a0 182f55 29bcb6 54fffd',
        '..a**a../a*a++a*a/*aa**aa*/##a..a##/.*x..x*./s.a**a.s/#a.**.a#/..a##a..',
        '...**.../..*xx*../.a*aa*a./a*a**a*a/..a**a../.a.**.a./..a**a../...aa...']
};
const faces=(u,v,w,h,d) => [
    [u+d,v+d,w,h,0], [u+2*d+w,v+d,w,h,-8], [u,v+d,d,h,-14],
    [u+w+d,v+d,d,h,-21],[u+d,v,w,d,14],[u+d+w,v,w,d,-30]
];
const contact = process.argv[3] && canvas(560,200);
function create(id,stage=0) {
    const [palette,face,mark]=cast[id];
    const [ink,main,rim,cloth,accent,glow]=palette.split(' ').map(s=>parseInt(s,16));
    const lit = [glow,0x39ecff,0xff6433,0xff224e][stage];
    const armor=['heavy','elite','boss'].includes(id);
    let base=canvas(), light=canvas();
    const flat=base, flatGlow=light;
    const inkMap={'#':ink,'.':cloth,'+':rim,'s':main,'a':accent};
    function stamp(x,y,pattern) {
        pattern.split('/').forEach((row,j)=>[...row].forEach((ch,i)=>{
            if(ch===' ')return;
            const bright=ch==='*'||ch==='x';
            let color=bright ? (ch==='x'?0xf3fffa:lit) : inkMap[ch];
            if(color==null)throw Error('unknown pixel '+ch);
            base.put(x+i,y+j,rgb(color));
            light.put(x+i,y+j,bright?rgb(id==='boss'&&base!==flat?0xffffff:color):0);
        }));
    }
    function box(uv,mat,kind) {
        faces(...uv).forEach(([x,y,w,h,shade],side)=>{
            for(let j=0;j<h;j++)for(let i=0;i<w;i++) {
                const noise=((x+i)*2791 ^ (y+j)*3137 ^ (i*j)*83 ^ id.length)>>>0;
                const edge=i===0||i===w-1;
                let color=mat,delta=shade+(noise%11)-5+(j===0?15:(j===h-1?-28:0));
                if(side<4) {
                    if(edge)delta+=i===0?11:-14;
                    if(kind==='body') {
                        if(j<2||j===8||j===10)color=cloth;
                        if(j===9)color=ink;
                        if(armor&&(j===2||j===6))color=rim;
                        if(i===1||i===w-2)color=ink;
                        if(j===9&&i%3===1)color=accent;
                    }
                    if(kind==='head') {
                        if(j===3||j===4)color=ink;
                        if(j===2)color=rim;
                        if(j===6&&side===1)color=cloth;
                        if(j===4&&i===3)color=accent;
                    }
                    if(kind==='arm'||kind==='leg') {
                        if(j===4||j===8)color=ink;
                        if(j===5||j===9)color=rim;
                        if(j>9)color=ink;
                        if(j===1||j===2)color=kind==='arm'?main:cloth;
                        if(j===2&&(side<2||side===3))color=accent;
                        if(j>4&&j<8&&edge)color=cloth;
                        if(id==='quick'&&j<9&&((i+j)%5)<2)color=accent;
                        if(id==='shade'&&j>=5&&((j+i*2)%5===0))color=main;
                        if(id==='spore'&&j<4&&noise%4===0)color=rim;
                    }
                    if(kind==='part') {
                        if(j===0||i===0)color=rim;
                        if(i===w-1||j===h-1)color=ink;
                        if(j===h-2&&w>4&&i%3)color=accent;
                    }
                }
                base.put(x+i,y+j,rgb(color,delta));
            }
        });
    }
    box([0,0,8,8,8],main,'head');
    box([16,16,8,12,4],main,'body');
    box([40,16,4,12,4],main,'arm');box([32,48,4,12,4],main,'arm');
    box([0,16,4,12,4],cloth,'leg');box([16,48,4,12,4],cloth,'leg');
    stamp(8,8,face);stamp(20,21,mark);stamp(32,21,mark);
    // Raised helmet band or frayed hood, asymmetric shoulder and knee appliqués.
    stamp(40,8,armor?'+a    a+/s#    #s/#      #':' s+   a /#      s');
    stamp(48,9,armor?'#ssssss#/.++++++./.a.  .a.':'  ++    / s     a');
    stamp(44,36,armor?'++++/saa#/####':'#++#/saas');
    stamp(52,52,id==='healer'?' ** /****/ ** ':'s++s/#aa#');
    stamp(4,41,'s++s/#ss#/ ## ');
    stamp(4,53,'#aa#/ ss / ## ');
    stamp(20,36,'++    ++/#      #');
    stamp(20,46,'#++aa++#');
    if(id==='quick')stamp(20,37,'aa      / aa     /  aa    /   aa   /    aa  /     aa /      aa');
    if(id==='shade')stamp(20,36,'#s    s#/# s  s #/   ss   /   ##   ');
    if(id==='spore'||id==='splitter') {
        stamp(40,10,' *    * /a      a');
        stamp(44,37,' a* / *a ');
        stamp(21,43,'*   * / a * a');
    }
    if(stage)stamp(20,30,stage===1?'  *  *  ':stage===2?' **  ** ':'********');
    if(stage){light.write(path.join(out,id+'_phase'+stage+'_glow.png'));return}
    flat.write(path.join(out,id+'.png'));flatGlow.write(path.join(out,id+'_glow.png'));
    base=canvas();light=canvas();base.fill(0,0,64,64,rgb(cloth));
    for(const spec of [[0,0,8,8,4],[24,0,6,5,6],[0,16,10,10,6],[32,16,8,4,2],[0,32,4,4,4],[16,32,2,2,2],[24,32,6,2,6]])
        box(spec,main,'part');
    stamp(4,4,mark);stamp(16,4,mark);
    stamp(34,18,armor?'s++aa++s/#......#/.**xx**./#.s##s.#':'..++++../.as##sa./#**..**#/..a##a..');
    stamp(4,36,'a**a/*xx*/*xx*/a**a');stamp(12,36,'aa*a/a**a/*xx*/a**a');
    for(const x of [18,22]) stamp(x,34,'**/**');
    stamp(30,6,armor?'++++++/s#ss#s/#.aa.#/aaaaaa/##..##':'++++++/a.aa.a/.aaaa./#.ss.#/######');
    stamp(6,22,'+ssssssss+/#aaa..aaa#/#s..##..s#/#s#ssss#s#/#s#ssss#s#/#s#ssss#s#/#s..##..s#/#aaa..aaa#/#ss.ss.ss#/##########');
    if(id==='spore')stamp(30,38,'*a**a*/aa**aa');
    base.write(path.join(out,id+'_parts.png'));light.write(path.join(out,id+'_parts_glow.png'));
    if(contact){
        const k=Object.keys(cast).indexOf(id),u=112*(k%5),v=100*Math.floor(k/5);
        contact.fill(u,v,112,100,rgb(0x152033));contact.fill(u+3,v+96,106,2,rgb(accent));
        function blit(src,x,y,w,h,a,b,z) {
            for(let j=0;j<h;j++)for(let i=0;i<w;i++){
                const c=src.get(x+i,y+j);
                if(c&255)contact.fill(u+a+i*z,v+b+j*z,z,z,c);
            }
        }
        blit(flat,8,8,8,8,16,1,3);blit(flat,40,8,8,8,16,1,3);
        blit(flat,20,20,8,12,16,25,3);blit(flat,20,36,8,12,16,25,3);
        blit(flat,44,20,4,12,4,25,3);blit(flat,36,52,4,12,40,25,3);
        blit(flat,4,20,4,12,16,61,3);blit(flat,20,52,4,12,28,61,3);
        blit(base,4,4,8,8,64,7,5);blit(flatGlow,8,8,8,8,64,50,5);
    }
}
for (const id of Object.keys(cast)) create(id);
for (let stage=1;stage<=3;stage++)create('boss',stage);
const effect=canvas();effect.fill(0,0,64,64,0xffffffff);effect.write(path.join(out,'effects.png'));
if(contact)contact.write(process.argv[3]);
