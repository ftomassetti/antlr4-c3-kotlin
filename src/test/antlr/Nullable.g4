grammar Nullable;

// Grammars for which follow-set collection explodes when completed subgraphs are traversed again.
// Note: decisions inside such nullable chains make the ANTLR tool itself overflow its stack (its LL(1) analysis
// walks the global follow), so the chains below avoid them or guard them with a predicate.

// A doubling chain of nullable rules: chain24 is reachable through 2^24 rule invocation sequences.
chain: chain0 B ;
chain0: chain1 chain1 ;
chain1: chain2 chain2 ;
chain2: chain3 chain3 ;
chain3: chain4 chain4 ;
chain4: chain5 chain5 ;
chain5: chain6 chain6 ;
chain6: chain7 chain7 ;
chain7: chain8 chain8 ;
chain8: chain9 chain9 ;
chain9: chain10 chain10 ;
chain10: chain11 chain11 ;
chain11: chain12 chain12 ;
chain12: chain13 chain13 ;
chain13: chain14 chain14 ;
chain14: chain15 chain15 ;
chain15: chain16 chain16 ;
chain16: chain17 chain17 ;
chain17: chain18 chain18 ;
chain18: chain19 chain19 ;
chain19: chain20 chain20 ;
chain20: chain21 chain21 ;
chain21: chain22 chain22 ;
chain22: chain23 chain23 ;
chain23: chain24 chain24 ;
chain24: ;

// The same chain, but the leaf can also match a token. The predicate keeps the ANTLR tool's analysis from
// walking the chain.
predicatedChain: predicatedChain0 B ;
predicatedChain0: predicatedChain1 predicatedChain1 ;
predicatedChain1: predicatedChain2 predicatedChain2 ;
predicatedChain2: predicatedChain3 predicatedChain3 ;
predicatedChain3: predicatedChain4 predicatedChain4 ;
predicatedChain4: predicatedChain5 predicatedChain5 ;
predicatedChain5: predicatedChain6 predicatedChain6 ;
predicatedChain6: predicatedChain7 predicatedChain7 ;
predicatedChain7: predicatedChain8 predicatedChain8 ;
predicatedChain8: predicatedChain9 predicatedChain9 ;
predicatedChain9: predicatedChain10 predicatedChain10 ;
predicatedChain10: predicatedChain11 predicatedChain11 ;
predicatedChain11: predicatedChain12 predicatedChain12 ;
predicatedChain12: predicatedChain13 predicatedChain13 ;
predicatedChain13: predicatedChain14 predicatedChain14 ;
predicatedChain14: predicatedChain15 predicatedChain15 ;
predicatedChain15: predicatedChain16 predicatedChain16 ;
predicatedChain16: predicatedChain17 predicatedChain17 ;
predicatedChain17: predicatedChain18 predicatedChain18 ;
predicatedChain18: predicatedChain19 predicatedChain19 ;
predicatedChain19: predicatedChain20 predicatedChain20 ;
predicatedChain20: predicatedChain21 predicatedChain21 ;
predicatedChain21: predicatedChain22 predicatedChain22 ;
predicatedChain22: predicatedChain23 predicatedChain23 ;
predicatedChain23: predicatedChain24 predicatedChain24 ;
predicatedChain24: {true}? | A ;

// Blocks with two nullable alternatives: every block doubles the paths reaching the rest of the rule.
alternatives: (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) (nullableA | nullableD) C ;
nullableA: {true}? | A ;
nullableD: {true}? | D ;

A: 'A';
B: 'B';
C: 'C';
D: 'D';
WS: [ \n\r\t] -> skip;
