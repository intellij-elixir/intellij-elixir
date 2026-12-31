defmodule Laid.Hooks do
  def on_mount(:first, _params, _session, socket), do: {:cont, {1, socket}}
  def on_mount(:default, _params, %{"early" => true}, socket), do: {:cont, {2, socket}}
  def on_mount(:default, _params, _session, socket), do: {:cont, {3, socket}}
  def on_mount(stage, _params, _session, socket) when stage in [:second, :third], do: {:cont, {4, socket}}
  def on_mount(:third, _params, _session, socket), do: {:cont, {5, socket}}
  def on_mount({:role, _role}, _params, _session, socket), do: {:cont, {6, socket}}
  def on_mount(_other, _params, _session, socket), do: {:cont, {7, socket}}
end

defmodule Laid.EarlyHooks do
  def on_mount(_any, _params, %{"early" => true}, socket), do: {:cont, {1, socket}}
  def on_mount(:first, _params, _session, socket), do: {:cont, {2, socket}}
  def on_mount(_any, _params, _session, socket), do: {:cont, {3, socket}}
  def on_mount(:second, _params, _session, socket), do: {:cont, {4, socket}}
end

defmodule Laid.HookedLive do
  use DemoWeb, :live_view

  on_mount {Laid.Hooks, :first}
  on_mount {Laid.Hooks, :default}
  on_mount {Laid.Hooks, :second}
  on_mount {Laid.Hooks, :third}
  on_mount {Laid.Hooks, :unlisted}
  on_mount {Laid.Hooks, {:role, :admin}}
  on_mount {Laid.EarlyHooks, :first}
  on_mount {Laid.EarlyHooks, :second}

  def render(assigns), do: ~H""
end

defmodule Laid.HooksRouter do
  use DemoWeb, :router

  live_session :bare, on_mount: {Laid.Hooks, :first} do
    live "/bare", Laid.HookedLive
  end

  live_session :two, on_mount: [{Laid.Hooks, :third}, {DemoWeb.UserAuth, :mount_current_scope}] do
    live "/two", Laid.HookedLive
  end
end

defmodule Laid.HookDefaults do
  defmacro __using__(_opts) do
    quote do
      def on_mount(:shared, _params, _session, socket), do: {:cont, {1, socket}}
      def on_mount(_any, _params, _session, socket), do: {:cont, {2, socket}}
    end
  end
end

defmodule Laid.UsingHooks do
  def on_mount(:own, _params, _session, socket), do: {:cont, {3, socket}}
  use Laid.HookDefaults
  def on_mount(:late, _params, _session, socket), do: {:cont, {4, socket}}
end

defmodule Laid.UsingHooksLive do
  use DemoWeb, :live_view

  on_mount {Laid.UsingHooks, :own}
  on_mount {Laid.UsingHooks, :shared}
  on_mount {Laid.UsingHooks, :late}

  def render(assigns), do: ~H""
end

defmodule Laid.ShortHooks do
  @doc "Takes no session."
  def on_mount(_any, _params, socket), do: {:cont, socket}
end

defmodule Laid.PrivateHooks do
  def mount(socket), do: on_mount(:default, %{}, %{}, socket)

  defp on_mount(_any, _params, _session, socket), do: {:cont, socket}
end

defmodule Laid.PromisedHooks do
  @doc "Is called before each mount."
  @callback on_mount(atom, map, map, term) :: {:cont, term}
end

defmodule Laid.UnmountableLive do
  use DemoWeb, :live_view

  on_mount {Laid.ShortHooks, :default}
  on_mount {Laid.PrivateHooks, :default}
  on_mount {Laid.PromisedHooks, :default}

  def render(assigns), do: ~H""
end

defmodule Laid.DelegatingHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.Hooks
end

defmodule Laid.RenamingHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.EnteringHooks, as: :enter
end

defmodule Laid.EnteringHooks do
  @doc "Enters a stage."
  def enter(:first, _params, _session, socket), do: {:cont, {1, socket}}
  def enter(:default, _params, _session, socket), do: {:cont, {2, socket}}
end

defmodule Laid.LostHooks do
  @doc "Goes nowhere."
  defdelegate on_mount(stage, params, session, socket), to: Laid.NoSuchHooks
end

defmodule Laid.RefusingHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.RoleHooks
end

defmodule Laid.RoleHooks do
  @doc "Takes a role."
  def on_mount({:role, _role}, _params, _session, socket), do: {:cont, socket}
end

defmodule Laid.DelegatedLive do
  use DemoWeb, :live_view

  on_mount {Laid.DelegatingHooks, :default}
  on_mount {Laid.RenamingHooks, :default}
  on_mount {Laid.LostHooks, :default}
  on_mount {Laid.RefusingHooks, :default}

  def render(assigns), do: ~H""
end

defmodule Laid.MixedHooks do
  def on_mount(:admin, _params, _session, socket), do: {:cont, {1, socket}}
  defdelegate on_mount(stage, params, session, socket), to: Laid.EarlyHooks
end

defmodule Laid.OutrankedHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.EarlyHooks
  def on_mount(:admin, _params, _session, socket), do: {:cont, {1, socket}}
end

defmodule Laid.PartlyLostHooks do
  def on_mount(:admin, _params, _session, socket), do: {:cont, {1, socket}}
  defdelegate on_mount(stage, params, session, socket), to: Laid.NoSuchHooks
end

defmodule Laid.ChainedHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.MixedHooks
end

defmodule Laid.WideningHooks do
  defdelegate on_mount(stage, params, session, socket, opts \\ []), to: Laid.WideHooks
end

defmodule Laid.WideHooks do
  def on_mount(:first, _params, _session, socket, _opts), do: {:cont, {1, socket}}
  def on_mount(:default, _params, _session, socket, _opts), do: {:cont, {2, socket}}
  def on_mount(_any, _params, _session, socket, _opts), do: {:cont, {3, socket}}
end

defmodule Laid.ShiftingHooks do
  defdelegate on_mount(kind \\ :hook, stage, params, session, socket), to: Laid.KindHooks
end

defmodule Laid.KindHooks do
  def on_mount(:hook, :first, _params, _session, socket), do: {:cont, {1, socket}}
  def on_mount(_kind, :default, _params, _session, socket), do: {:cont, {2, socket}}
  def on_mount(_kind, _stage, _params, _session, socket), do: {:cont, {3, socket}}
end

defmodule Laid.LoopingHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.LoopedHooks
end

defmodule Laid.LoopedHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.LoopingHooks
end

defmodule Laid.MixedLive do
  use DemoWeb, :live_view

  on_mount {Laid.MixedHooks, :admin}
  on_mount {Laid.MixedHooks, :default}
  on_mount {Laid.OutrankedHooks, :admin}
  on_mount {Laid.PartlyLostHooks, :admin}
  on_mount {Laid.PartlyLostHooks, :default}
  on_mount {Laid.ChainedHooks, :admin}
  on_mount {Laid.ChainedHooks, :default}
  on_mount {Laid.WideningHooks, :default}
  on_mount {Laid.ShiftingHooks, :default}
  on_mount {Laid.LoopingHooks, :default}
  on_mount {Laid.FarHooks, :default}

  def render(assigns), do: ~H""

  def call(socket), do: Laid.FarHooks.on_mount(:default, %{}, %{}, socket)
end

defmodule Laid.FarHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.NearHooks
end

defmodule Laid.NearHooks do
  defdelegate on_mount(stage, params, session, socket), to: Laid.LostHooks
end

defmodule Laid.ForwardedLive do
  use DemoWeb, :live_view

  on_mount {Laid.OuterHooks, :first}
  on_mount {Laid.OptionalHooks, :first}
  on_mount {Laid.SplicedHooks, :first}

  def render(assigns), do: ~H""
end

defmodule Laid.HookForward do
  defmacro __using__(to: to) do
    quote do
      defdelegate on_mount(stage, params, session, socket), to: unquote(to)
    end
  end
end

defmodule Laid.OuterHooks do
  use Laid.HookForward, to: Laid.InnerHooks
end

defmodule Laid.InnerHooks do
  use Laid.HookForward, to: Laid.EarlyHooks
end

defmodule Laid.OptionalHooks do
  if System.get_env("STRICT_HOOKS") do
    defdelegate on_mount(stage, params, session, socket), to: Laid.EarlyHooks
  end

  def on_mount(:first, _params, _session, socket), do: {:cont, {1, socket}}
end

defmodule Laid.HookSplice do
  defmacro __using__(_opts) do
    args = Macro.generate_arguments(4, __MODULE__)

    quote do
      defdelegate on_mount(kind \\ :hook, unquote_splicing(args)), to: Laid.KindHooks
    end
  end
end

defmodule Laid.SplicedHooks do
  use Laid.HookSplice
end
