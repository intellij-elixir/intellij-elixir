@type status :: :ok | :error
@type status(a) :: a when a: term
@spec status(a) :: a when a: term
@status status = :ok
@type inner :: (x = integer)
