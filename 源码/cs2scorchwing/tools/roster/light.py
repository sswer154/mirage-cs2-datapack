"""Rainport V0.6 specialist suits. Positions are absolute 1/16-block pivots.

Facing -Z, operator's right +X. Accessories, including the two different tank
assemblies, have local pivots so they can recoil independently of the jacket.
"""

SIDES = ((1, 'r'), (-1, 'l'))


def gear(m, kind):
    if kind not in ('volatile', 'cinder', 'spotter'):
        raise ValueError(kind)
    _chassis(m, kind)
    {'volatile': _volatile, 'cinder': _cinder, 'spotter': _spotter}[kind](m)


def _chassis(m, kind):
    """Shared tailoring; the ratio between boots, armour and fabric varies."""
    b = m.box
    haz = kind == 'volatile'
    fire = kind == 'cinder'
    scout = kind == 'spotter'
    wide = 3.38 if scout else 3.88
    deep = 3.25 if scout else 3.85
    boots = 3.65 if scout else 4.05
    colour = 'cloth' if scout else 'shell'
    b('pelvis', 'work_trousers', 0,12.49,.05, 7.53,2.62,4.62, colour)
    b('pelvis', 'belt', 0,13.33,0, 8.12,1.24,5.14, 'rubber')
    b('pelvis', 'belt_lock', 0,13.34,-2.74, 1.77,.94,.48, 'brass' if fire else 'iron')
    b('torso', 'underlayer', 0,18.68,.03, 7.18,9.93,4.34, colour)
    b('torso', 'coat', 0,19.99,-.03, 7.91,6.84,4.97, 'shell')
    b('torso', 'neck_gasket', 0,23.76,.04, 5.19,1.99,4.31, 'rubber')
    for s, side in SIDES:
        thigh, shin = 'thigh_'+side, 'shin_'+side
        arm, wrist = 'arm_'+side, 'fore_'+side
        x, u = 2.35*s, 6*s
        b(thigh, 'trouser_'+side, x,9.26,0, wide,5.58,deep, colour)
        b(thigh, 'thigh_band_'+side, x,8.17,-.03, wide+.14,.72,deep+.12,
          'white' if haz else ('panel' if fire else 'strap'))
        b(thigh, 'knee_joint_'+side, x,6.47,.08, wide-.44,1.76,deep-.41, 'rubber')
        b(shin, 'gaiter_'+side, x,4.17,.06, wide-.12,4.08,deep-.24, colour)
        b(shin, 'knee_pad_'+side, x,5.65,-deep/2, wide-.57,2.06,.85, 'dark' if haz else 'iron')
        b(shin, 'knee_ridge_'+side, x,5.89,-deep/2-.45, wide-1.22,.41,.17, 'panel' if scout else 'iron')
        b(shin, 'cuff_'+side, x,3.03,.06, wide+.23,.79,deep+.26, 'panel' if fire else 'rubber')
        b(shin, 'boot_'+side, x,1.68,-.39, boots-.16,2.16,deep+1.22, 'rubber')
        b(shin, 'steel_toe_'+side, x,1.31,-deep/2-.75, boots-.18,1.49,1.26, 'dark' if scout else 'iron')
        b(shin, 'sole_'+side, x,.36,-.58, boots,.72,deep+1.96, 'rubber')
        b(arm, 'shoulder_joint_'+side, 4.44*s,21.86,.03, 2.41,2.74,3.19, 'cloth')
        b(arm, 'jacket_sleeve_'+side, u,20.26,.06, wide-.30,5.63,deep+.30, 'shell' if not scout else 'cloth')
        b(arm, 'elbow_'+side, u,17.34,.10, wide-.68,1.75,deep-.39, 'rubber')
        b(wrist, 'sleeve_'+side, u,15.15,-.03, wide-.37,3.9,deep, colour)
        b(wrist, 'glove_cuff_'+side, u,13.84,-.04, wide-.09,1.25,deep+.23, 'dark')
        b(wrist, 'glove_'+side, u,12.25,-.14, wide-.59,2.54,deep-.32, 'rubber')
        b(wrist, 'thumb_'+side, u-.96*s,12.37,-deep/2, .99,1.5,.92, 'strap' if fire else 'iron')
        b(wrist, 'knuckles_'+side, u+(wide/2-.30)*s,11.96,-.40, .41,1.18,deep-1.42,
          'iron' if not fire else 'brass')


def _volatile(m):
    """Orange pressure suit with a hood lock, twin respirators and red vessel."""
    b = m.box
    b('head','hood', 0,27.85,.07, 8.34,7.89,7.57,'shell')
    b('head','hood_superior', 0,31.73,.15, 6.73,1.07,6.09,'panel')
    b('head','glass_bezel', 0,28.38,-3.77, 7.64,4.92,1.18,'rubber')
    b('head','pressure_glass', 0,28.66,-4.30, 6.83,3.47,.68,'visor')
    b('head','sun_peak', 0,30.89,-4.05, 7.95,.78,2.01,'panel')
    b('head','respirator', 0,25.55,-4.13, 4.63,2.93,1.64,'dark')
    b('head','intake', 0,25.48,-5.11, 2.44,1.84,.64,'iron')
    b('head','intake_mesh', 0,25.45,-5.46, 1.82,1.27,.22,'vent')
    b('head','hood_seam', 0,28.06,3.88, .69,7.10,.29,'panel')
    b('torso','neck_seal', 0,23.61,.19, 7.89,.99,6.42,'dark')
    b('torso','neck_flange', 0,23.99,.15, 7.64,.43,6.55,'white')
    b('torso','zipper', 0,19.74,-2.54, .41,6.6,.19,'rubber')
    b('torso','timer_casing', 0,18.48,-2.93, 4.22,3.55,1.25,'dark')
    b('torso','timer_stripe', 0,17.50,-3.55, 4.02,.89,.19,'hazard')
    b('torso','timer_inset', 0,19.06,-3.58, 3.32,1.17,.16,'rubber')
    for i in range(3):
        b('torso','timer_bar_'+str(i), i*.98-.98,19.07,-3.69, .57,.70,.11,'hot')
    b('torso','pack_frame', 0,18.86,2.67, 6.82,9.38,1.12,'iron')
    m.joint('tank','torso',0,20,3.04)
    # The two overlapping rectangular lobes leave an octagonal section.
    b('tank','red_vessel', 0,18.97,5.8, 6.41,10.24,4.42,'red')
    b('tank','red_vessel_spine', 0,18.97,5.8, 4.65,10.18,6.04,'red')
    b('tank','cap', 0,24.29,5.78, 4.52,1.13,4.13,'iron')
    b('tank','valve_housing', 0,25.31,5.75, 2.45,1.34,2.63,'brass')
    b('tank','stem', 0,26.24,5.75, .92,1.17,.92,'iron')
    b('tank','valve_wheel', 0,26.98,5.75, 3.29,.52,2.33,'red')
    b('tank','foot_ring', 0,13.69,5.77, 5.12,.85,4.89,'dark')
    for j,y in enumerate((15.27,22.33)):
        b('tank','brace_'+str(j), 0,y,5.83, 6.77,.99,4.83,'dark')
        b('tank','brace_buckle_'+str(j), 0,y,5.83, 5.07,1.05,6.29,'iron')
        b('tank','strap_stripe_'+str(j), 0,y,9.01, 4.37,.61,.15,'hazard')
    b('tank','diamond',0,18.88,8.91, 2.77,2.77,.21,'white',(0,0,45))
    b('tank','diamond_core',0,18.88,9.04, 2.20,2.20,.16,'red',(0,0,45))
    b('tank','alert_stem',0,19.18,9.17, .55,1.22,.15,'hot')
    b('tank','alert_dot',0,18.07,9.17, .52,.48,.15,'hot')
    for s,side in SIDES:
        b('head','eye_'+side, s*1.77,28.52,-4.69, 2.16,.54,.15,'light',(0,0,s*7))
        b('head','ear_gasket_'+side, s*4.18,27.86,.03, .65,3.75,3.92,'dark')
        b('head','ear_cap_'+side, s*4.55,27.86,.03, .31,2.44,2.65,'panel')
        b('head','ear_latch_'+side, s*4.73,27.85,.03, .18,.82,1.30,'bolt')
        b('head','filter_body_'+side, s*2.78,25.25,-4.26, 2.13,2.45,2.09,'iron',(0,-s*12,0))
        b('head','filter_band_'+side, s*2.94,25.25,-4.96, 2.28,2.58,.55,'panel',(0,-s*12,0))
        b('head','filter_grille_'+side, s*3.03,25.25,-5.34, 1.72,1.98,.40,'vent',(0,-s*12,0))
        b('torso','harness_'+side, s*2.74,20.1,-2.62, 1.03,6.53,.51,'strap',(0,0,-s*8))
        b('torso','clasp_'+side, s*2.81,21.10,-2.98, 1.38,1.03,.36,'iron')
        b('torso','reflector_'+side, s*2.81,21.12,-3.16, 1.03,.38,.13,'white')
        b('torso','suit_fold_'+side, s*2.45,15.50,-2.22, 2.65,1.96,.69,'shell')
        b('pelvis','belt_pouch_'+side, s*2.61,13.13,-2.67, 2.41,2.01,1.26,'strap')
        b('pelvis','flap_'+side, s*2.61,13.59,-3.34, 2.47,.75,.32,'panel')
        b('tank','gauge_socket_'+side, s*3.32,19.01,5.75, .79,3.94,1.33,'dark')
        b('tank','sight_glass_'+side, s*3.76,19.27,5.75, .20,2.67,.68,'hot')
        b('tank','rail_'+side, s*2.57,24.48,5.68, .46,1.90,2.36,'red')
        b('arm_'+side,'deltoid_'+side, s*6.06,22.08,.04, 4.05,3.06,4.78,'panel')
        b('arm_'+side,'shoulder_bump_'+side, s*8.01,22.12,.07, .59,2.10,3.10,'shell')
        b('arm_'+side,'high_viz_'+side, s*6,19.10,.05, 3.91,1.23,4.38,'white')
        b('arm_'+side,'safety_seam_'+side, s*6,18.61,.04, 3.99,.38,4.42,'dark')
        b('fore_'+side,'wrist_hazard_'+side, s*6,14.75,-.04, 3.93,.72,4.06,'hazard')
        b('thigh_'+side,'cargo_pocket_'+side, s*4.38,9.67,.12, .72,2.52,2.70,'panel')
        b('shin_'+side,'boot_zip_'+side, s*4.13,4.43,-.31, .55,1.92,1.33,'strap')


def _cinder(m):
    """A heat-damaged firefighter. Asymmetric shield, coat and hose hand."""
    b=m.box
    b('head','hood', 0,27.45,.03, 7.49,7.16,7.07,'rubber')
    b('head','mask', 0,26.84,-3.72, 6.96,5.14,1.02,'iron')
    b('head','smoked_shield', 0,27.40,-4.26, 6.63,3.17,.49,'visor')
    b('head','mask_chin', 0,25.08,-4.15, 3.80,2.62,1.83,'dark')
    b('head','breather', 0,25.10,-5.10, 2.75,1.93,.65,'brass')
    b('head','mesh', 0,25.10,-5.49, 1.97,1.31,.20,'vent')
    b('head','melted_lens', 1.43,27.46,-4.53, 3.25,.58,.19,'hot',(0,0,7))
    b('head','lens_crack_a', 1.72,28.16,-4.65, .28,1.73,.13,'light',(0,0,34))
    b('head','lens_crack_b', 2.26,26.89,-4.64, .26,1.51,.13,'light',(0,0,-19))
    b('head','eye_slit', -1.86,27.54,-4.51, 1.84,.35,.15,'light')
    b('head','brim', 0,29.57,.45, 10.03,.82,10.75,'red')
    b('head','peak_trim', 0,29.62,-4.99, 9.62,.49,.31,'brass')
    b('head','nape_brim', 0,29.13,5.62, 8.87,.73,2.45,'red',(18,0,0))
    b('head','helmet', 0,30.97,.43, 8.19,2.46,8.23,'red')
    b('head','helmet_top', 0,32.31,.27, 6.64,1.09,6.84,'red')
    b('head','helmet_fin', 0,32.82,.25, 1.03,.89,7.85,'brass')
    b('head','badge_rim', 0,31.32,-3.82, 3.29,2.95,.75,'brass')
    b('head','badge', 0,31.34,-4.22, 2.53,2.37,.25,'rubber')
    b('head','shield_number', 0,31.39,-4.38, .61,1.76,.20,'panel')
    b('head','shield_tick', -.36,31.98,-4.39, .55,.54,.19,'panel')
    b('torso','turnout_collar', 0,23.46,.02, 7.72,1.08,5.64,'dark')
    b('torso','turnout_base', 0,15.65,.07, 7.92,3.50,4.87,'shell')
    b('torso','reflector_broad', 0,17.22,-.03, 8.08,1.38,5.24,'panel')
    b('torso','reflector_core', 0,17.20,-.05, 8.19,.45,5.37,'white')
    b('torso','buttons_vest', -.53,18.92,-2.81, .75,9.13,.43,'dark')
    for i in range(4):
        b('torso','quick_release_'+str(i), -.55,15.81+1.92*i,-3.07, 1.24,.45,.37,'brass')
    b('torso','chest_scar', 1.68,20.50,-2.62, 2.60,3.11,.50,'rubber',(0,0,-8))
    for j,(x,y,z,a) in enumerate([(2.38,21,-2.94,22),(1.98,20,-2.97,-40),(1.66,19.52,-2.98,17)]):
        b('torso','crack_'+str(j), x,y,z, .26,1.38,.20,'hot',(0,0,a))
    b('torso','left_pocket', -2.50,20.35,-2.76, 2.32,2.58,.98,'cloth')
    b('torso','left_pocket_flap', -2.48,21.25,-3.32, 2.39,.73,.30,'panel')
    b('torso','fuel_plate', 0,18.86,2.62, 7.24,9.43,1.02,'iron')
    m.joint('tank','torso',0,20,3)
    for s,side in SIDES:
        arm,hand='arm_'+side,'fore_'+side
        b('head','ear_guard_'+side, s*3.78,26.71,.93, .87,5.04,4.34,'cloth')
        b('head','helmet_patch_'+side, s*4.11,30.97,.49, .25,.74,4.31,'panel')
        b('head','helmet_rail_'+side, s*2.19,32.80,.38, .58,.60,6.86,'dark')
        b('torso','pack_strap_'+side, s*3.39,20.68,-2.56, .65,5.64,.65,'strap')
        b('pelvis','skirt_'+side, s*2.36,11.96,2.20, 3.79,4.22,1.30,'shell',(6,0,0))
        b('pelvis','coat_edge_'+side, s*2.34,10.44,2.75, 3.83,.65,.64,'panel')
        b('pelvis','utility_'+side, s*2.78,13.07,-2.55, 2.39,1.91,1.32,'cloth')
        b('pelvis','utility_tab_'+side, s*2.77,13.18,-3.29, .62,1.25,.26,'brass')
        b(arm,'shoulder_'+side, s*6.1,22.46,.05, 4.31,2.19,4.72,'dark' if s==1 else 'red')
        b(arm,'reflector_'+side, s*6,19.63,.05, 3.79,1.59,4.32,'panel')
        b(arm,'sleeve_silver_'+side,s*6,19.63,.05,3.92,.56,4.42,'white')
        b(hand,'glove_wrap_'+side,s*6,14.67,.04,3.82,.65,4.02,'panel')
        b('thigh_'+side,'band_rim_'+side,s*2.35,8.14,-.03,4.12,.29,4.06,'white')
        b('shin_'+side,'boot_tab_'+side, s*4.24,3.12,.22,.46,1.21,1.66,'panel')
        x=s*1.91
        b('tank','bottle_'+side,x,19.21,4.76,3.27,9.10,3.72,'iron' if s==-1 else 'dark')
        b('tank','dome_'+side,x,23.96,4.79,2.51,.94,3.08,'iron')
        b('tank','tap_'+side,x,24.72,4.81,1.45,.94,1.63,'brass')
        b('tank','spill_'+side,x,18.86,6.68,1.51,3.51,.30,'rubber')
        b('tank','fuel_'+side,x,18.47 if s==-1 else 19.32,6.87,.74,1.77 if s==-1 else 2.04,.18,'light')
        for j,y in enumerate((15.97,22.20)):
            b('tank','binding_'+side+str(j),x,y,4.79,3.58,1.09,4.07,'red' if j else 'rubber')
    b('arm_r','pauldron_crack', 6.13,22.61,-2.34, 2.48,.47,.30,'hot',(0,0,-22))
    b('arm_l','station_roundel', -8.26,22.31,0, .29,1.67,1.87,'brass')
    b('tank','crossover', 0,25.05,4.81, 4.01,.81,.94,'dark')
    b('tank','coupling',3.69,17.71,4.63,1.57,1.71,1.76,'brass')
    b('tank','return_hose',4.24,15.30,4.73,1.13,4.17,1.21,'rubber')
    b('tank','return_elbow',4.26,13.40,4.12,1.52,1.46,2.61,'brass')
    b('tank','burning_tip',4.27,13.13,2.77,.98,.91,.39,'hot')
    m.joint('nozzle','fore_r',7.58,15.7,-.15)
    b('nozzle','mount',7.91,15.74,.17,1.21,2.14,3.67,'iron')
    b('nozzle','nozzle_pipe',8.67,15.64,-.96,1.64,1.59,6.23,'red')
    b('nozzle','nozzle_ring',8.67,15.64,-4.11,2.12,2.10,1.10,'brass')
    b('nozzle','nozzle_source',8.67,15.64,-4.73,1.50,1.49,.28,'rubber')
    b('nozzle','nozzle_fuel',8.67,15.23,-4.92,.72,.66,.23,'hot')
    b('nozzle','leaking_oil',8.67,14.55,-4.94,.34,1.05,.32,'light')
    b('nozzle','leaking_drop',8.67,14.02,-4.92,.51,.56,.54,'hot')


def _spotter(m):
    """Comms operator. Monocular laser rangefinder and asymmetric VHF set."""
    b=m.box
    b('head','balaclava',0,27.33,.14, 6.87,6.51,6.48,'cloth')
    b('head','faceplate',0,26.39,-3.29, 5.50,3.58,1.31,'dark')
    b('head','mask_vents',0,25.86,-4.01, 3.13,1.47,.33,'vent')
    b('head','goggles',0,28.14,-3.48, 7.17,2.74,1.39,'rubber')
    b('head','blue_lens',-1.48,28.18,-4.18, 3.31,1.89,.47,'visor')
    b('head','focus_slit',-1.64,28.25,-4.45, 2.04,.34,.13,'cyan')
    b('head','helmet',0,30.12,.25, 7.92,2.26,7.28,'shell')
    b('head','helmet_dome',0,31.19,.37, 6.05,1.18,5.74,'panel')
    b('head','helmet_front',0,29.91,-3.68, 7.43,.67,2.12,'shell')
    b('head','scope_mount',1.69,30.24,-4.01, 1.15,1.88,2.09,'iron')
    b('head','rear_patch',0,30.38,3.90, 4.62,.76,.24,'white')
    for s,side in SIDES:
        b('head','helmet_rail_'+side,s*3.98,30.10,.06,.53,.93,4.82,'dark')
        b('head','earpiece_'+side,s*3.79,27.67,.65,1.47,3.76,3.31,'rubber')
        b('head','ear_cup_'+side,s*4.51,27.64,.63,.62,2.47,2.32,'panel')
        b('head','ear_stud_'+side,s*4.83,27.72,.58,.20,.73,.73,'bolt')
    b('head','headset_boom',-3.93,26.67,-1.96,.46,.54,4.81,'iron',(-18,0,0))
    b('head','headset_mic',-3.50,25.97,-4.17,1.73,.79,.92,'rubber')
    m.joint('laser','head',1.69,28.20,-3.99)
    b('laser','scope_chassis',1.69,28.24,-4.76,3.06,2.88,2.35,'iron')
    b('laser','scope_tube',1.69,28.24,-5.96,2.65,2.63,1.43,'dark')
    b('laser','scope_rim',1.69,28.24,-6.70,2.15,2.13,.33,'red')
    b('laser','scope_glass',1.69,28.24,-6.92,1.57,1.55,.29,'light')
    b('laser','beam_core',1.69,28.24,-7.12,.57,.55,.19,'hot')
    b('laser','dial',3.31,28.21,-5.21,.46,1.23,1.31,'brass')
    b('torso','scarf',0,23.58,-.13,7.70,1.28,5.69,'panel')
    b('torso','carrier',0,19.69,-2.48,6.09,5.19,1.68,'dark')
    b('torso','front_rig',0,20.61,-3.38,5.28,2.53,.52,'shell')
    b('torso','signal_badge',-.75,20.62,-3.67,3.41,1.53,.30,'rubber')
    for i in range(3):
        b('torso','meter_'+str(i),-1.68+i*.87,20.26+i*.17,-3.88,.46,.45+i*.34,.20,'light')
    b('torso','ptt',1.88,20.57,-3.66,.66,1.75,.49,'brass')
    b('torso','harness',0,15.91,-.09,7.88,2.52,4.81,'cloth')
    for i in range(4):
        x=1.86*i-2.79
        b('torso','mag_'+str(i),x,16.53,-2.95,1.63,2.86,1.27,'shell')
        b('torso','mag_lid_'+str(i),x,17.25,-3.52,1.71,1.01,.43,'panel')
        b('torso','mag_clasp_'+str(i),x,16.57,-3.67,.49,.67,.21,'strap')
    b('torso','pack_sled',0,19.14,2.56, 6.42,8.23,.91,'strap')
    for s,side in SIDES:
        b('torso','shoulder_webbing_'+side,3.28*s,20.53,-2.64,1.01,5.80,.60,'strap')
        b('torso','clip_'+side,3.28*s,21.58,-3.02,1.25,.79,.40,'iron')
        b('arm_'+side,'armour_'+side,6*s,21.90,-.07,3.67,2.61,4.10,'shell')
        b('arm_'+side,'insignia_'+side,7.88*s,21.81,-.05,.23,1.06,2.58,'white')
        b('arm_'+side,'arm_band_'+side,6*s,18.53,.03,3.31,.65,3.74,'panel')
        b('fore_'+side,'bracer_'+side,6*s,15.51,-1.68,2.77,2.04,.48,'iron')
        b('fore_'+side,'bracer_dot_'+side,6*s,15.62,-1.98,1.32,.45,.31,'rubber')
        b('thigh_'+side,'rig_holster_'+side,4.19*s,9.76,.17,.97,3.22,2.63,'shell')
        b('thigh_'+side,'holster_cap_'+side,4.46*s,10.94,.18,.81,1.04,2.76,'panel')
        b('shin_'+side,'ankle_guard_'+side,2.35*s,3.79,-1.50,2.55,1.55,.45,'shell')
    b('fore_l','tablet_case',-7.73,15.26,.11,1.31,3.42,3.54,'dark')
    b('fore_l','map',-8.45,15.36,.09,.27,2.31,2.78,'visor')
    b('fore_l','crosshair_v',-8.62,15.41,.05,.15,1.89,.26,'cyan')
    b('fore_l','crosshair_h',-8.64,15.41,.08,.17,.28,2.38,'cyan')
    m.joint('radio','torso',0,20,2.84)
    b('radio','radio_body',0,19.72,4.53,7.21,9.22,3.64,'dark')
    b('radio','radio_lid',0,24.20,4.51,7.43,1.22,3.82,'panel')
    b('radio','radio_hatch',0,19.18,6.44,6.38,7.11,.70,'shell')
    b('radio','frequency_scale',-.62,21.31,6.89,4.17,1.51,.42,'rubber')
    b('radio','frequency_line',-.67,21.34,7.13,3.36,.46,.18,'cyan')
    b('radio','speaker',-.64,18.93,6.92,4.37,2.46,.51,'vent')
    b('radio','tuning',2.31,21.26,6.97,1.09,1.28,.93,'brass')
    b('radio','ptt_light',2.26,19.73,6.90,.55,.80,.43,'light')
    b('radio','access_plate',0,16.48,6.79,5.26,1.17,.37,'iron')
    for s,side in SIDES:
        b('radio','frame_'+side,3.56*s,19.57,5.76,.54,8.51,1.76,'iron')
        b('radio','socket_'+side,2.65*s,25.15,5.16,1.21,1.41,1.32,'rubber')
    b('radio','short_aerial',-2.65,26.63,5.16,.75,2.73,.78,'dark')
    b('radio','short_tip',-2.65,28.07,5.16,.94,.51,.95,'brass')
    m.joint('aerial','radio',2.65,25.48,5.16)
    b('aerial','aerial_foot',2.65,26.76,5.16,.83,2.91,.84,'iron')
    b('aerial','whip',2.65,30.43,5.16,.39,5.81,.41,'dark')
    b('aerial','aerial_lamp',2.65,33.40,5.16,.67,.70,.68,'light')
