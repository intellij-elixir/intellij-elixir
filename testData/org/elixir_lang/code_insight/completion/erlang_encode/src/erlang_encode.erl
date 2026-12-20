-module(erlang_encode).
-moduledoc "`embedded/ebin` holds this module compiled with `debug_info`, as OTP ships its own modules; `external` holds the same `.beam` with that chunk moved to `doc/chunks`.".
-export([encode/1, encode/2]).

-doc "`Data` encoded.".
-spec encode(Data :: binary()) -> binary().
encode(Data) -> encode(Data, #{}).

-doc "`Data` encoded as `Options` say.".
-spec encode(Data :: binary(), Options :: map()) -> binary().
encode(Data, _Options) -> Data.
