module phoenix.machines;

extend Machine {
    fn phoenixTier(&self) -> Int {
        return 1;
    }
}

extend Furnace {
    fn describe(&self) -> String {
        return self.name() + ", a phoenix machine";
    }
}
