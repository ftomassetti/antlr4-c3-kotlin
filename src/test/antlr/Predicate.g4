grammar Predicate;

@members {
    public boolean allowLorem = true;
    public boolean walkDelay = false;

    public boolean markWalk() {
        if (walkDelay) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return true;
    }
}

start: rule36 ;
rule36: {this.allowLorem}? LOREM | IPSUM ;
timeoutRule: {this.markWalk()}? LOREM* AMET ;

LOREM: 'LOREM';
IPSUM: 'IPSUM';
AMET: 'AMET';
WS: [ \n\r\t] -> skip;
