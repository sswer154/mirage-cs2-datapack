"""Rainport's three industrial heavies. Absolute Blockbench pivots, 16 units/m."""

from math import asin, atan2, degrees, dist


def _bar(m, bone, name, a, b, width, depth, mat):
    """Join two end faces using a local +Y rod and an X then Z rotation."""
    dx, dy, dz = (q - p for p, q in zip(a, b))
    length = dist(a, b)
    centre = [(p + q) / 2 for p, q in zip(a, b)]
    m.box(bone, name, *centre, width, length, depth, mat,
          (degrees(asin(dz / length)), 0, -degrees(atan2(dx, dy))))


def _frame(m, kind):
    b = m.box
    winch = kind == 'winch'
    breaker = kind == 'breaker'
    guard = kind == 'bulwark'
    accent = 'brass' if winch else 'red' if breaker else 'white'

    # Padded undersuit and the three independently moving cuirass sections.
    b('pelvis', 'hip_block', 0, 12.1, 0, 8.8, 3.1, 5.1, 'cloth')
    b('pelvis', 'duty_belt', 0, 13.2, 0, 9.3, 1.85, 5.65, 'rubber')
    b('pelvis', 'belt_latch', 0, 13.2, -2.98, 2.6, 1.52, .6, 'iron')
    b('pelvis', 'latch_tongue', -.52, 13.2, -3.33, .8, .86, .24, accent)
    b('torso', 'pressure_suit', 0, 18.82, 0, 8.36, 9.78, 5.28, 'cloth')
    b('torso', 'waist_guard', 0, 15.28, -.1, 8.66, 2.12, 5.81, 'panel')
    b('torso', 'under_rib', 0, 17.2, -.17, 8.84, 1.65, 6.12, 'dark')
    b('torso', 'chest_shell', 0, 20.4, -.27, 9.25, 5.27, 6.35, 'shell')
    b('torso', 'neck_seal', 0, 23.5, 0, 6.38, 1.81, 5.63, 'rubber')
    b('torso', 'raised_collar', 0, 23.43, 1.7, 8.93, 1.28, 3.62, 'panel')
    b('torso', 'spine_mount', 0, 19.5, 3.1, 7.72, 7.72, 1.53, 'dark')
    for sign, side in ((1, 'r'), (-1, 'l')):
        arm = 'arm_' + side
        fore = 'fore_' + side
        thigh = 'thigh_' + side
        shin = 'shin_' + side
        x = 2.35 * sign
        # Visible gait breaks at the hips, knees and ankle cuffs.
        b(thigh, 'trouser_' + side, x, 8.91, 0, 4.05, 5.94, 4.51, 'cloth')
        b(thigh, 'thigh_strap_' + side, x, 8.64, .02, 4.29, 1.2, 4.78, 'strap')
        b(thigh, 'outer_plate_' + side, sign * 4.49, 8.86, -.12,
          .91, 3.5, 3.9, 'panel' if winch else 'shell')
        b(thigh, 'hip_pouch_' + side, sign * 3.16, 11.86, -2.69, 2.55, 2.7, 1.22, 'strap')
        b(thigh, 'pocket_flap_' + side, sign * 3.16, 12.36, -3.37, 2.63, .86, .38, 'panel')
        b(shin, 'calf_' + side, x, 4.11, .03, 3.82, 4.8, 4.1, 'dark')
        b(shin, 'knee_joint_' + side, x, 6.09, .2, 4.28, 1.93, 3.65, 'iron')
        b(shin, 'knee_cap_' + side, x, 5.9, -2.13, 3.88, 2.45, 1.59, 'shell')
        b(shin, 'shin_guard_' + side, x, 3.56, -2, 3.35, 2.23, 1.02, 'panel')
        b(shin, 'calf_band_' + side, x, 3.03, .08, 4.13, .71, 4.5, accent)
        b(shin, 'boot_' + side, x, 1.56, -.53, 4.24, 2.03, 5.48, 'rubber')
        b(shin, 'boot_tread_' + side, x, .38, -.79, 4.4, .76, 6.19, 'dark')
        b(shin, 'toe_cap_' + side, x, 1.51, -3.08, 4.18, 1.46, 1.8,
          'iron' if breaker else 'panel')
        b('torso', 'suspend_' + side, sign * 3.22, 20.48, -3.59, 1.08, 5.07, .52, 'strap')
        b('torso', 'strap_clip_' + side, sign * 3.22, 19.3, -3.9, 1.26, 1.14, .29, 'iron')

        # A broad silhouette reads as armour even without the held tool.
        ax = sign * 6.4
        b(arm, 'sleeve_' + side, ax, 19.58, .12, 3.44, 5.35, 4.32, 'cloth')
        b(arm, 'upper_cuff_' + side, ax, 18.66, .06, 3.88, 1.78, 4.6, 'panel')
        b(arm, 'pauldron_' + side, sign * 6.94, 22, .05,
          5.06 if breaker else 4.69, 4.62 if breaker else 3.67, 6.29, 'shell')
        b(arm, 'shoulder_ridge_' + side, sign * 7.02, 24.38 if breaker else 23.92, .04,
          4.55, .97, 5.84, 'iron' if breaker else 'panel')
        b(arm, 'shoulder_stripe_' + side, sign * 8.21, 21.92, -3.2, .97, 3.4, .49, accent)
        b(arm, 'elbow_pin_' + side, ax, 17.11, .04, 3.78, 2.2, 3.82, 'rubber')

        if (sign == 1 and (winch or breaker)) or (sign == -1 and guard):
            continue
        b(fore, 'forearm_' + side, ax, 14.97, -.41, 3.74, 4.18, 4.53, 'shell')
        b(fore, 'wrist_band_' + side, ax, 13.6, -.39, 3.94, .91, 4.78, 'iron')
        b(fore, 'gauntlet_' + side, ax, 11.75, -.64, 3.47, 2.9, 3.98, 'rubber')
        b(fore, 'knuckles_' + side, ax, 11.8, -2.54, 3.13, 1.64, .87, 'panel')
        b(fore, 'thumb_' + side, sign * 4.98, 12.29, -1.68, 1.06, 1.95, 1.81, 'strap')


def _bulwark(m):
    b = m.box
    # A flat patrol helmet, face shield and external communications set.
    b('head', 'balaclava', 0, 27.38, 0, 7.21, 6.7, 7.12, 'dark')
    b('head', 'riot_helmet', 0, 30.92, .03, 8.55, 3.05, 8.09, 'shell')
    b('head', 'helmet_crown', 0, 32.63, .14, 7.09, .9, 6.79, 'panel')
    b('head', 'helmet_brim', 0, 29.68, -2.36, 8.72, .95, 5.07, 'panel')
    b('head', 'rank_strip', 0, 31, -4.11, 4.42, .68, .32, 'white')
    b('head', 'visor_surround', 0, 28, -3.67, 7.94, 2.96, 1.34, 'iron')
    b('head', 'smoked_glass', 0, 28, -4.21, 7.41, 2.45, .71, 'visor')
    b('head', 'eye_slit', 0, 28.28, -4.61, 5.21, .57, .21, 'cyan')
    b('head', 'jaw_armour', 0, 25.39, -3.38, 5.88, 2.26, 1.41, 'panel')
    b('head', 'breather', 0, 25.49, -4.14, 3.21, 1.52, .51, 'vent')
    for s in (-1,1):
        b('head', 'ear_cup', s * 3.99, 28.17, .27, 1.52, 3.72, 3.84, 'panel')
        b('head', 'receiver_bar', s * 4.75, 28.8, .4, .34, .73, 3.05, 'white')
        b('torso', 'battery_cell', s * 1.7, 19.53, 4.6, 3.21, 6.94, 2.56, 'panel')
        b('torso', 'battery_lid', s * 1.7, 22.78, 4.62, 3.1, 1.01, 2.83, 'iron')
        b('torso', 'battery_lamp', s * 1.7, 21.63, 5.94, 1.71, .61, .32, 'cyan')
        b('torso', 'battery_vent', s * 1.7, 18.11, 5.98, 2.43, 2.85, .44, 'vent')
    b('head', 'headset_aerial', -4.12, 31.7, 1.42, .49, 4.53, .54, 'iron')
    b('head', 'aerial_tip', -4.12, 34.03, 1.42, .6, .68, .63, 'light')
    b('torso', 'service_badge', 0, 20.44, -3.57, 4.91, 3.35, .58, 'panel')
    b('torso', 'badge_marker', 0, 20.5, -3.95, 3.09, .71, .39, 'white')
    # A short shock baton stays with the right hand after shield failure.
    b('fore_r', 'baton_grip', 6.4, 11.88, -2.44, 1.38, 5.32, 1.28, 'dark')
    b('fore_r', 'baton_guard', 6.4, 13.7, -3.42, 3.11, .8, 1.65, 'edge')
    _bar(m,'fore_r','shock_baton',(6.4,13.7,-3.46),(7.22,22.69,-5.21),1.74,1.58,'rubber')
    _bar(m,'fore_r','inductor',(7.17,22.22,-5.13),(7.34,24.1,-5.48),1.96,1.84,'cyan')
    b('fore_r', 'baton_tip', 7.34, 24.27, -5.5, 1.52, .7, 1.55, 'dark')

    # Only this joint is hidden when the plate breaks.
    b('fore_l', 'raised_wrist', -6.21, 17.12, -2.16, 3.27, 3.56, 4.7, 'panel')
    b('fore_l', 'plate_hand', -6, 17, -5.2, 2.96, 3.4, 2.82, 'rubber')
    m.joint('shield','fore_l',-6,17,-6.3)
    def plate(name,x,y,z,w,h,d,mat):
        b('shield',name,x-.6,y,z,w,h,d,mat)
    plate('standoff',-5.25,17,-6.82,2.5,6.62,1.3,'iron')
    plate('plate_core',0,17.51,-8.39,15.6,15.62,1.95,'panel')
    plate('plate_skin',0,17.58,-9.51,14.1,14.72,.59,'shell')
    plate('lower_bumper',0,9.96,-8.74,14.35,1.46,2.96,'rubber')
    plate('low_vis',0,11.84,-9.93,13.7,1.43,.41,'hazard')
    plate('view_lower',0,25.31,-8.72,15.1,1.02,2.47,'iron')
    plate('view_upper',0,29.88,-8.51,13.3,1.42,2.19,'panel')
    plate('view_white',0,29.86,-9.65,9.45,.58,.29,'white')
    for s in (-1,1):
        plate('frame',7.46*s,17.85,-8.64,1.41,14.7,2.82,'iron')
        plate('rail',7.55*s,18.04,-10.06,.58,11.96,.41,'panel')
        plate('glass_side',5.87*s,27.56,-8.47,3.27,3.94,2.16,'shell')
        plate('visor_post',4.39*s,27.58,-8.63,.64,3.87,2.66,'dark')
        plate('corner_emit',5.94*s,27.83,-9.67,.86,2.56,.47,'cyan')
        plate('corner_foot',6.9*s,10.44,-8.68,1.82,1.97,3.41,'panel')
        for y in (14.16,22.45):
            plate('rivet',7.53*s,y,-10.35,.86,.86,.29,'bolt')
        plate('access_line',5.17*s,21.77,-9.86,3.53,1.37,.39,'white')
    # Ivory anchor insignia with illuminated eye and upswept flukes.
    plate('crest',0,18.87,-9.86,6.99,9.38,.49,'dark')
    plate('shank',0,18.52,-10.18,1.01,5.85,.34,'white')
    plate('stock',0,20.04,-10.23,4.23,.82,.33,'white')
    plate('anchor_eye',0,21.95,-10.22,2.4,2.12,.36,'white')
    plate('recognition_light',0,21.95,-10.46,.94,.94,.29,'light')
    for s in (-1,1):
        z = -10.24 + .014*s
        _bar(m,'shield','fluke',(-.6,15.57,z),(-.6+s*2.48,16.86,z),1.02,.4,'white')
        plate('fluke_tip',2.52*s,17.29,-10.27,1.13,1.37,.44,'white')


def _winch(m):
    b = m.box
    # Salvage diver helmet with a single recessed porthole.
    b('head','helmet_base',0,27.97,.2,7.86,7.14,7.96,'shell')
    b('head','crown',0,31.42,.16,6.72,1.42,6.66,'brass')
    b('head','dorsal_fin',0,32.27,.2,1.19,1.23,6.12,'panel')
    b('head','muzzle_seal',0,25.06,-2.9,6.73,1.66,2.83,'rubber')
    b('head','mouth_grill',0,25,-4.41,3.59,1.01,.5,'vent')
    b('head','porthole_back',0,28.48,-3.97,5.63,5.12,1.31,'iron')
    b('head','porthole_lens',0,28.48,-4.83,4.46,4.36,.77,'visor')
    b('head','signal_lens',0,28.48,-5.22,2.58,2.55,.31,'light')
    b('head','pupil',-.35,28.71,-5.36,.88,.92,.36,'white')
    for s in (-1,1):
        b('head','port_side',2.51*s,28.48,-4.96,.86,3.26,1.11,'brass')
        b('head','port_cap',0,28.48+2.37*s,-4.97,3.66,.76,1.17,'brass')
        b('head','ear_valve',4.12*s,28,.17,1.45,3.71,3.84,'panel')
        b('head','ear_hub',4.9*s,28,.18,.51,2.15,2.44,'bolt')
        b('head','cheek_pipe',3.26*s,26.71,-3.49,1.14,3.49,1.37,'dark')
    b('head','torch_rack',-2.68,31.8,-2.04,2.02,1.89,3.19,'panel')
    b('head','lamp',-2.68,31.8,-3.65,1.49,1.31,.42,'cyan')
    b('torso','life_preserver',0,22.35,-3.39,5.65,2.22,1.09,'orange')
    b('torso','suit_lock',0,19.32,-3.89,3.18,3.17,1.49,'panel')
    b('torso','suit_meter',0,19.86,-4.67,2.23,.66,.29,'light')
    b('torso','suit_hose',-.95,17.35,-3.66,1.03,2.44,.98,'dark')
    b('torso','pressure_plate',0,19.01,4.36,8.29,8.74,2.11,'panel')
    # Cable drum winds horizontally across the back.
    for s in (-1,1):
        b('torso','drum_wheel',s*3.81,19.34,6.2,1.08,7.2,5.81,'shell')
        b('torso','drum_axle',s*4.45,19.33,6.24,.61,3.73,3.58,'iron')
        b('torso','drum_cap',s*4.85,19.35,6.2,.35,1.92,1.86,'bolt')
        b('torso','clamp',s*2.92,23.27,5.93,1.09,1.27,4.21,'hazard')
        b('torso','guard',s*2.9,19.45,9.01,.66,6.72,.84,'brass')
    for i in range(8):
        b('torso','rope_%02d'%i,-2.87+i*.82,19.36,6.69,.79,5.45,4.62 if i%2 else 4.29,
          'rubber' if i%2 else 'iron')
    b('torso','haul_bracket',0,22.54,8.94,6.64,.89,.85,'panel')
    b('torso','safety_gate',0,16.34,8.91,6.75,1.08,.84,'hazard')
    b('torso','lead',4.65,20.37,4.55,1.75,2.02,2.9,'rubber')
    b('arm_r','elbow_conduit',6.28,19.37,2.9,2.35,3.79,1.41,'brass')
    b('arm_l','lifeline',-8.2,21.93,.16,1.12,2.91,6.39,'hazard')

    # Right forearm is replaced from the elbow down, pivoting as one launcher.
    m.joint('winch_arm','arm_r',6.8,17,0)
    def mech(name,x,y,z,w,h,d,mat):
        b('winch_arm',name,7.3+x,17+y,z,w,h,d,mat)
    mech('socket',.04,-.29,.37,5.87,4.89,5.86,'panel')
    mech('socket_axle',3.07,-.34,.52,1.1,3.61,3.48,'iron')
    mech('bearing',3.76,-.34,.52,.66,2.26,2.14,'light')
    mech('cable_thrower',0,0,-5.64,4.46,3.71,7.88,'iron')
    mech('thrower_jacket',0,0,-4.52,5.28,4.64,4.82,'shell')
    mech('charge_coil',0,-.1,-8.47,5.28,4.51,2.03,'panel')
    mech('muzzle',0,-.1,-9.91,4.36,3.92,1.44,'dark')
    mech('muzzle_glow',0,-.05,-10.66,3.52,2.97,.46,'light')
    mech('feed',0,.01,-10.92,2.19,1.82,.24,'rubber')
    mech('warning',0,2.38,-4.72,4.91,.48,2.86,'hazard')
    mech('sight',.16,2.36,-8.28,1.07,.97,1.71,'visor')
    mech('dot',.16,2.36,-9.17,.58,.54,.28,'hot')
    for s in (-1,1):
        mech('slide',s*2.74,-.19,-5.54,.76,1.64,6.93,'dark')
        mech('slider_light',s*3.13,-.19,-6.11,.26,.76,4.44,'light')
        mech('rail_nut',s*3.12,-.19,-3.12,.49,1.17,1.14,'bolt')
    # The red lug and both heavy barbs leave the barrel together. Cable
    # between hook and muzzle is drawn by the ability while extended.
    m.joint('hook','winch_arm',7.3,17,-10.8)
    m.joint('cable','winch_arm',7.3,17,-10.5)
    b('cable','braided line',7.3,17,-11,.49,.49,1,'edge')
    b('hook','steel_pin',7.3,17,-11.79,1.7,1.63,2.41,'edge')
    b('hook','red_clevis',7.3,17,-13.07,3.15,2.61,1.67,'red')
    b('hook','pin_cap',7.3,17,-14,1.4,1.26,.54,'brass')
    for s in (-1,1):
        _bar(m,'hook','hook_bow',(7.3+s*.87,17,-13.16),(7.3+s*3.51,17,-14.5),1.65,1.57,'iron')
        _bar(m,'hook','hook_tip',(7.3+s*3.51,17,-14.55),(7.3+s*3.73,17,-11.41),1.36,1.31,'edge')
        b('hook','hook_marker',7.3+s*3.53,17,-14.84,1.28,1.43,.83,'brass')


def _breaker(m):
    b = m.box
    # Recessed welding mask inside a tall forward impact cage.
    b('head','hard_hat',0,28.32,-.36,8.19,7.18,7.73,'panel')
    b('head','welding_shell',0,29.84,-1.16,8.53,4.96,6.81,'shell')
    b('head','reinforced_ridge',0,32.53,-.86,5.89,1.21,5.86,'iron')
    b('head','brow',0,30.65,-4.74,8.31,1.31,1.41,'dark')
    b('head','welding_glass',0,28.92,-4.91,7.39,1.93,1.14,'visor')
    b('head','red_line',0,29.18,-5.54,6.12,.7,.26,'hot')
    b('head','mask_point',0,26.46,-4.47,5.2,3.2,2.09,'dark')
    for i in range(5):
        b('head','respirator_tooth',i-2,26.33,-5.59,.53,2.28-.29*abs(i-2),.59,'iron')
    for s in (-1,1):
        b('head','impact_bolt',s*4.18,28,-1.26,1.24,3.43,3.74,'rubber')
        b('head','temple',s*4.86,28,-1.3,.48,1.93,2.02,'bolt')
        b('head','cheek_shield',s*3.22,26.5,-4.21,1.76,3.1,1.53,'shell')
        b('head','crown_guard',s*2.7,32.35,-.5,1.03,1.42,6.65,'dark')
        b('torso','collar_guard',s*3.34,24.17,-3.14,2.77,2.92,2.43,'dark')
        b('torso','gambeson',s*2.35,19,-3.87,4.33,5.15,1.69,'panel')
        z = -4.95 + .018*s
        _bar(m,'torso','safety_yoke',(0,19,z),(s*4.08,22.59,z),1.24,.69,'orange')
        b('torso','chest_clamp',s*3.6,17.49,-4.92,1.05,1.23,.6,'bolt')
        arm='arm_r' if s==1 else 'arm_l'
        b(arm,'pauldron_skirt',s*9.32,21.64,.1,1.43,5.05,6.28,'panel')
        b(arm,'guard_cap',s*8.25,24.81,-.08,3.99,1.1,6.69,'shell')
        b(arm,'hazard_edge',s*9.99,22.79,.13,.74,1.35,5.61,'hazard')
        b(arm,'pad_bolt',s*9.27,21.7,-3.23,1.06,1.06,.63,'bolt')
    b('torso','chest_catch',0,19.11,-5.19,2.32,2.06,.69,'dark')
    b('torso','working_light',0,19.11,-5.63,1.32,.86,.31,'light')
    b('fore_l','pile_glove',-7.4,15.21,-1.09,3.07,4.38,4.43,'iron')
    b('fore_l','glove_circuit',-7.4,15.62,-3.38,2.3,1.85,.61,'vent')

    # The rear pressure manifold is a separately addressable hit location.
    m.joint('pump','torso',0,19,5.8)
    def pump(name,x,y,z,w,h,d,mat):
        b('pump',name,x,y,z,w,h,d,mat)
    pump('reservoir',0,19.45,4.65,8.51,9,2.8,'panel')
    pump('heat_sink',0,19.33,6.07,7.67,7.12,1.32,'vent')
    pump('valve_shell',0,19.9,6.93,4.07,6.26,2.13,'red')
    pump('bleed_valve',0,19.9,7.94,2.78,5.32,.99,'hot')
    for y in (17.22,19.88,22.53):
        pump('pressure_clamp',0,y,8.42,4.39,.64,.57,'iron')
    for s in (-1,1):
        pump('piston_cylinder',s*3.44,19.74,6.83,1.94,9.36,2.35,'dark')
        pump('piston_liner',s*3.44,19.16,7.93,1.02,6.82,.69,'brass')
        pump('piston_ring',s*3.44,23.9,6.79,2.26,1.51,2.87,'shell')
        pump('piston_shaft',s*3.44,25.77,6.8,1.31,2.81,1.4,'edge')
        pump('plunger',s*3.44,27,6.74,2.46,1.95,2.71,'iron')
        pump('rear_emitter',s*3.44,26.94,8.22,1.28,.73,.36,'hot')
        pump('hydraulic_feed',s*3.4,24,4.71,1.07,6.66,1.23,'rubber')
    pump('rear_stop',0,14.99,6.14,8.28,1.54,3.53,'hazard')
    pump('anti_roll_bar',0,25.42,4.31,7.86,1.14,1.06,'iron')

    # An offset grip leaves the central sightline unobstructed. The shaft
    # leans outward to clear the right pauldron as the hammer swings.
    _bar(m,'fore_r','actuator_sleeve',(6.7,17.26,-.21),(8.53,12.39,-3.61),3.63,3.6,'panel')
    _bar(m,'fore_r','arm_ram',(8.21,17,.04),(10.03,12.66,-3.44),1.39,1.42,'iron')
    b('fore_r','hammer_glove',8.5,12.4,-3.6,3.76,3.07,3.86,'rubber')
    b('fore_r','finger_plate',8.4,12.2,-5.52,3.15,2,.53,'iron')
    m.joint('hammer','fore_r',8.5,12.4,-3.6)
    _bar(m,'hammer','hammer_shaft',(5.96,7.5,-3.6),(14,23,-3.6),1.62,1.58,'iron')
    _bar(m,'hammer','shock_grip',(6.53,8.58,-3.6),(10.06,15.41,-3.6),1.79,1.78,'rubber')
    _bar(m,'hammer','counterweight',(5.76,7.12,-3.6),(6.59,8.74,-3.6),2.4,2.47,'brass')
    _bar(m,'hammer','cylinder',(10.17,15.6,-3.6),(12.95,21.07,-3.6),2.38,2.39,'shell')
    _bar(m,'hammer','neck_band',(11.44,18.05,-3.6),(12,19.13,-3.6),2.56,2.62,'hazard')
    def head(name,x,y,z,w,h,d,mat):
        b('hammer',name,14+x,23+y,z,w,h,d,mat)
    head('breaker_head',0,0,-3.6,6.54,6.01,8.67,'panel')
    head('impact_chamber',0,0,-4.92,7.04,6.47,3.35,'shell')
    head('packing',0,0,-7.39,6.16,5.65,2.02,'rubber')
    head('heated_seam',0,0,-8.19,6.53,6.24,.85,'hot')
    head('face',0,0,-9.12,7.19,6.71,1.24,'iron')
    head('ram',0,0,-9.96,5.89,5.36,.66,'dark')
    for s in (-1,1):
        head('face_tooth',s*1.76,0,-10.43,1.19,5.33,.57,'edge')
        head('side_socket',s*3.48,0,-4.99,.58,3.87,2.78,'rubber')
        head('side_pin',s*3.9,0,-4.99,.51,2.17,2.12,'bolt')
        head('rear_jaw',s*2.14,0,.67,1.76,4.25,1.62,'shell')
    head('trailing_spine',0,0,1.22,2.94,4.12,2.19,'iron')
    head('power_track',0,0,-10.42,.73,4.21,.53,'light')
    head('wear_indicator',0,3.15,-4.9,5.85,.83,2.03,'hazard')


def gear(m, kind):
    """Populate a builder with the standard twelve humanoid pivots."""
    outfit = {'bulwark': _bulwark, 'winch': _winch, 'breaker': _breaker}[kind]
    _frame(m, kind)
    outfit(m)
