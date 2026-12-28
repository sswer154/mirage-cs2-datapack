// Original Metro Zero pixel materials. Run "node tools/hunt_atlases.cjs [output-dir]".
// HuntBossModel uses 8 x 4 tiles of 16 px. Row four is emissive. No source image or dependency.
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const out = process.argv[2] || path.resolve(__dirname, '../src/main/resources/assets/cs2coopmodels/textures/hunt');
const palettes = {
    shield_butcher: [
        '384551','96a3a6','1d232a','e77a24','ffe091','263037','b34e1e','522e24',
        'eeb24e','6b8088','27313a','604738','354554','5c2721','423535','dcc8a0',
        'b74a15','241e20','455460','502319','2e8899','c0c9be','50352a','54473b',
        'ff9e18','fff2aa','ff3e23','41efff','f473ff','fffce4','ff6813','ffcb42'],
    crimson_archon: [
        '3c2039','ddbaa0','211324','aa173b','fce8cd','52152b','77152e','481631',
        'd4394a','96556b','380e27','6b1a38','43162a','82193f','51203e','ffe0b0',
        'b72132','291123','590e35','cf8e75','782662','fff1cd','aa234b','9c625f',
        'ff7040','ffd1ac','ff1342','79f6ff','fa40ee','fff8dd','ff205d','ff7191'],
    hunt_objectives: [
        '394856','b0c0bd','17232e','ca562c','ecefad','28394b','be321e','5d2127',
        'efa62d','596c7a','1c384b','671732','2c4355','5e1737','633443','d9ceb7',
        'cc251e','202334','315263','bf3442','3494b0','d2ddcf','9b133c','c0836e',
        'ff9822','fff2aa','ff2743','50f5fd','ee43ff','f7fbff','ff1c59','ffe05a']
};
const rgb = str => [0, 2, 4].map(i => parseInt(str.slice(i, i + 2), 16));
const u32 = n => { const b = Buffer.alloc(4); b.writeUInt32BE(n >>> 0); return b; };
function chunk(name, bytes) {
    const data = Buffer.concat([Buffer.from(name), bytes]);
    return Buffer.concat([u32(bytes.length), data, u32(zlib.crc32(data))]);
}
function atlas(name, palette) {
    const width = 128, height = 64;
    const pixels = Buffer.alloc(height * (width * 3 + 1));
    const base = palette.map(rgb);
    const bone = name === 'crimson_archon';
    let seed = 0x4d5a3030;
    const random = () => ((seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0) >>> 16) / 65536;
    for (let tile = 0; tile < 32; tile++) {
        for (let y = 0; y < 16; y++) for (let x = 0; x < 16; x++) {
            const edge = Math.min(x, y, 15 - x, 15 - y), bx = Math.min(x, 15 - x), by = Math.min(y, 15 - y);
            const radius = Math.hypot(x - 7.5, y - 7.5);
            let mat = tile, shade = Math.round((random() - .5) * 13);
            if (tile < 24) {
                // Raised highlights and occluded lower edges on all armour plates.
                if (edge === 0) shade -= 27;
                else if (y === 1 || x === 1) shade += 17;
                else if (x === 14 || y === 14) shade -= 18;
                else shade += 4 - (y >> 1);
            }
            if ([0, 1, 3, 6, 12, 21].includes(tile)) {
                if (bone) {
                    if (y === 3 + (bx >> 1) || x === 5 + (y >> 2)) shade -= 19;
                    if (y === 2 + (bx >> 1)) shade += 14;
                } else {
                    if ((x + y * 3) % 17 < 3 && random() < .18) mat = 9;
                    if (bx === 2 && by === 2) { mat = 1; shade += 18; }
                    if (bx === 2 && by === 3) shade -= 42;
                    if (tile === 6 && edge === 3) shade -= 30;
                }
            }
            if (tile === 2 || tile === 7 || tile === 11 || tile === 22) {
                shade += ((y + (x >> 2)) % 5 === 0) ? 12 : -5;
                if ((x + (y >> 2)) % 7 === 0) shade -= 14;
            }
            if (tile === 4 || tile === 17) {
                mat = (x + y + (tile === 17 ? 4 : 0)) % 8 < 4 ? 8 : 2;
                if (random() < .035) mat = 9;
            }
            if (tile === 5 || tile === 18) {
                if (edge > 1) {
                    mat = y % 3 ? 2 : 9;
                    if (tile === 18 && bx < 4) mat = 0;
                }
            }
            if (tile === 9 && (x % 5 === 1)) shade += 22;
            if (tile === 10 && (x % 3 !== 0 || y % 3 !== 0)) mat = 2;
            if (tile === 12 && (edge === 2 || edge === 3)) mat = 2;
            if (tile === 13) {
                if (radius < 6) mat = 7;
                if (radius < 4) mat = 3;
                if (radius < 2) mat = 26;
            }
            if (tile === 14 || tile === 23 || tile === 15) {
                if (x === 5 + Math.round(Math.sin(y) * 1.7) + (y >> 2) || y === 7 - (x >> 1) && x < 7) mat = 2;
                if (x === 9 - (y >> 2)) shade += 16;
            }
            if (tile === 16) {
                // Hazard triangle and exclamation mark.
                const inside = (y + 1) / 2 - Math.abs(x - 7.5);
                if (inside >= 0 && y < 14) mat = inside < 1 || y === 13 ? 2 : 8;
                if (bx === 7 && (y >= 5 && y <= 8 || y === 11)) mat = 2;
            }
            if (tile === 19) {
                // Spore sigil, an enclosed almond with a split pupil.
                if (bx + 2 * by > 12) mat = 2;
                if (bx + 2 * by > 15) mat = 30;
                if (bx === 7 && by >= 5) mat = 25;
            }
            if (tile === 20) {
                if (bx === 3 || bx === 4) shade += 50;
                if (by < 2) mat = 0;
            }
            if (tile >= 24) {
                shade += Math.round(9 - radius * 3);
                if (tile === 27 || tile === 28) {
                    if (bx < 2 || by < 2) shade -= 36;
                    if (bx === 4 || by === 5) shade += 32;
                }
                if (tile === 30 && radius < 4) mat = 31;
            }
            const offset = ((tile >> 3) * 16 + y) * (width * 3 + 1) + 1 + ((tile % 8) * 16 + x) * 3;
            base[mat].forEach((v, i) => pixels[offset + i] = Math.max(0, Math.min(255, v + shade)));
        }
    }
    const header = Buffer.concat([u32(width), u32(height), Buffer.from([8, 2, 0, 0, 0])]);
    return Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'), chunk('IHDR', header),
        chunk('IDAT', zlib.deflateSync(pixels, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}
fs.mkdirSync(out, { recursive: true });
for (const [name, palette] of Object.entries(palettes)) {
    fs.writeFileSync(path.join(out, name + '.png'), atlas(name, palette));
}
