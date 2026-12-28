from city import outer, ticket
from deep import drain_detail, hatchery, pump, reactor, runtime, sewage, sluice, ward
from kit import portals, supply, tile
from layout import R
from metro_blocks import safe
from rails import depot, freight, mall, station, substation


def furnish():
    for k in R:
        tile(k)
    for k in safe:
        supply(k)
    outer()
    ticket()
    mall()
    station()
    substation()
    freight()
    depot()
    pump()
    sewage()
    sluice()
    drain_detail()
    ward()
    hatchery()
    reactor()
    portals()


def live_objects():
    runtime()
