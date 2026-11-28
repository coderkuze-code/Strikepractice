package ga.strikepractice.api;

public interface EloCalculator {

    void calculateElo(EloChange elos);

    class EloChange {
        private final int winnerOldElo;
        private final int loserOldElo;
        private int winnerNewElo;
        private int loserNewElo;

        public EloChange(int winnerOldElo, int loserOldElo, int winnerNewElo, int loserNewElo) {
            this.winnerOldElo = winnerOldElo;
            this.loserOldElo = loserOldElo;
            this.winnerNewElo = winnerNewElo;
            this.loserNewElo = loserNewElo;
        }

        public int getWinnerOldElo() {
            return winnerOldElo;
        }

        public int getLoserOldElo() {
            return loserOldElo;
        }

        public int getWinnerNewElo() {
            return winnerNewElo;
        }

        public void setWinnerNewElo(int winnerNewElo) {
            this.winnerNewElo = winnerNewElo;
        }

        public int getLoserNewElo() {
            return loserNewElo;
        }

        public void setLoserNewElo(int loserNewElo) {
            this.loserNewElo = loserNewElo;
        }
    }
}
