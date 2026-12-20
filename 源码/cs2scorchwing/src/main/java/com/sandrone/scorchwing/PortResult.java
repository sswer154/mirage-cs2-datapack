package com.sandrone.scorchwing;

import java.util.List;

/** One read-only presentation, personalised on the server. No entity identifiers on the wire. */
public record PortResult(String result,String difficulty,String grade,int score,int party,int retries,int flags,
        int cleared,int totalSeconds,List<Integer> actSeconds,List<Integer> phaseSeconds,int bossSeconds,
        List<Member> members,int self,List<Best> records){
    public record Member(String name,String state,int damage,int kills,int elites,int special,int bossDamage,
            int weakHits,int rescues,int lures,int taken,int downs,int disarms,int income,int spent,
            String weapon,List<String> honors){}
    public record Best(String difficulty,int wins,int seconds,String grade,boolean noDown,boolean noTicket,boolean noRetry){}
}
